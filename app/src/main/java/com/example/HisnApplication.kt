package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import com.example.data.AppDatabase
import com.example.data.SecurityRepository
import com.example.data.channel.TelegramCredentialStore
import com.example.data.cloud.CloudRepository
import com.example.security.KeystoreVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HisnApplication : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val vault: KeystoreVault by lazy { KeystoreVault(this) }
    val securityRepository: SecurityRepository by lazy { SecurityRepository(this) }
    val telegramCredentials: TelegramCredentialStore by lazy { TelegramCredentialStore(vault) }
    val cloudRepository: CloudRepository by lazy { CloudRepository(this, securityRepository) }

    override fun onCreate() {
        super.onCreate()
        // Installed first, and wrapped: if installing the handler ever threw, the app would die at
        // boot with nothing recorded, which is the one thing the handler exists to prevent.
        runCatching { com.example.core.CrashGuard.install(this) }
        runCatching { createNotificationChannels() }
        runCatching { com.example.sms.BotPoolCoordinator.shared.attachPersistence(this) }
        // An install that upgrades keeps its configuration in the vault; this refreshes the plain
        // snapshot the notification listener reads, so an upgrade cannot leave it stale.
        runCatching { securityRepository.refreshNotificationCapturePolicy() }
        // Self-heal monitors, listener binding, and forwarding service whenever the OS spins up
        // the process (upgrade, alarm, receiver, or user launch).
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                val license = securityRepository.evaluateActiveLicense()
                val audit = securityRepository.runSecurityAudit()
                val config = securityRepository.getForwardingConfig()
                if (license is com.example.data.LicenseSessionState.ActiveUser &&
                    !audit.hasCriticalThreat &&
                    config.isForwardingEnabled
                ) {
                    com.example.sms.SmsWatchdogJobService.schedule(this@HisnApplication)
                    com.example.sms.KeepAliveAlarmReceiver.schedule(this@HisnApplication)
                    if (config.notificationForwardingEnabled &&
                        com.example.sms.PermissionsHelper.getSnapshot(this@HisnApplication).notificationAccessGranted &&
                        !com.example.sms.NotificationRelayService.isEffectivelyConnected()
                    ) {
                        com.example.sms.NotificationRelayService.rebindIfNeeded(this@HisnApplication)
                    }
                    if (config.isReadyToForward) {
                        com.example.sms.SmsForwardService.startOrKick(this@HisnApplication)
                    }
                }
            }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return

            val serviceChannel = NotificationChannel(
                getString(R.string.notification_channel_id),
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(serviceChannel)

            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttr = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val alertChannel = NotificationChannel(
                getString(R.string.alert_channel_id),
                getString(R.string.alert_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.alert_channel_desc)
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 350L, 180L, 450L)
                enableLights(true)
                setSound(soundUri, audioAttr)
                setShowBadge(true)
            }
            manager.createNotificationChannel(alertChannel)
        }
    }
}
