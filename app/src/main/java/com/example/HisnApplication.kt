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
