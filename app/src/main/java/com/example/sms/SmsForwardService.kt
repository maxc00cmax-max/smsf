package com.example.sms

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.HisnApplication
import com.example.MainActivity
import com.example.R
import com.example.data.LicenseSessionState
import com.example.data.SectionMatchMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SmsForwardService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var retryLoopJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Immediately enter foreground with lightweight notification (no Main-thread Keystore IO)
        startForegroundCompat(buildNotification(getString(R.string.service_notification_title), getString(R.string.service_notification_text_paused)))
        startRetryMonitorLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            refreshNotificationAsync()
            drainWithWakeLock()
        }
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startRetryMonitorLoop() {
        retryLoopJob?.cancel()
        retryLoopJob = serviceScope.launch {
            while (isActive) {
                delay(45_000L)
                val app = applicationContext as? HisnApplication ?: break
                val repo = app.securityRepository
                val license = repo.evaluateActiveLicense()
                val audit = repo.runSecurityAudit()
                val config = repo.getForwardingConfig()

                if (license !is LicenseSessionState.ActiveUser ||
                    audit.hasCriticalThreat ||
                    !config.isForwardingEnabled
                ) {
                    stopSelfCleanly()
                    break
                }
                refreshNotificationAsync()
                drainWithWakeLock()
            }
        }
    }

    private suspend fun drainWithWakeLock() {
        val powerMgr = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerMgr?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hisn:sms_dispatch_wl")
        runCatching { wakeLock?.acquire(45_000L) }
        try {
            SmsDispatcher(this).drainQueue()
        } finally {
            runCatching {
                if (wakeLock?.isHeld == true) wakeLock.release()
            }
        }
    }

    private fun refreshNotificationAsync() {
        val app = applicationContext as HisnApplication
        val repo = app.securityRepository
        val license = repo.evaluateActiveLicense()
        val config = repo.getForwardingConfig()

        val text = when {
            license !is LicenseSessionState.ActiveUser ->
                getString(R.string.service_notification_locked)
            !config.isForwardingEnabled || !config.isReadyToForward ->
                getString(R.string.service_notification_text_paused)
            config.isNotificationSourceReady && !config.isSmsSourceReady ->
                getString(R.string.service_notification_text_notif, config.notificationPackages.size, config.targetPhoneNumber)
            config.matchMode == SectionMatchMode.ALL_SMS ->
                getString(R.string.service_notification_text_all, config.targetPhoneNumber)
            else ->
                getString(
                    R.string.service_notification_text_section,
                    config.sectionName,
                    config.targetPhoneNumber
                )
        }
        val mgr = getSystemService(NotificationManager::class.java)
        mgr?.notify(NOTIFICATION_ID, buildNotification(getString(R.string.service_notification_title), text))
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setSmallIcon(R.drawable.ic_notification_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingOpen)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun stopSelfCleanly() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        retryLoopJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.example.action.HISN_STOP_SERVICE"
        private const val NOTIFICATION_ID = 4401

        fun startOrKick(context: Context): Boolean {
            val intent = Intent(context, SmsForwardService::class.java)
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, SmsForwardService::class.java))
            }
        }
    }
}
