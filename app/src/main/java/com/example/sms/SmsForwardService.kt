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
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import com.example.data.SectionMatchMode
import com.example.data.SecurityRepository
import com.example.security.HeartbeatDecision
import com.example.security.LicenseHeartbeatPolicy
import com.example.security.LicenseHeartbeatState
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
    private var lastPruneAtMs = 0L
    private var lastInboxCatchUpAtMs = 0L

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
            val app = applicationContext as HisnApplication
            val config = app.securityRepository.getForwardingConfig()
            val license = app.securityRepository.evaluateActiveLicense()
            if (license is LicenseSessionState.ActiveUser && !app.securityRepository.runSecurityAudit().hasCriticalThreat) {
                runInboxCatchUpIfDue(app, config, System.currentTimeMillis())
            }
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
                delay(LOOP_INTERVAL_MS)
                val app = applicationContext as? HisnApplication ?: break
                val repo = app.securityRepository
                val license = repo.evaluateActiveLicense()
                val audit = repo.runSecurityAudit()
                val config = repo.getForwardingConfig()
                val now = System.currentTimeMillis()

                if (license !is LicenseSessionState.ActiveUser ||
                    audit.hasCriticalThreat ||
                    !config.isForwardingEnabled
                ) {
                    stopSelfCleanly()
                    break
                }

                runHeartbeatIfDue(app, repo, license, now)
                val decision = LicenseHeartbeatPolicy.decide(
                    repo.getHeartbeatState(),
                    now,
                    repo.isCloudBackendConfigured()
                )

                // A revoked or expired licence ends the service: the rows are marked failed with
                // the reason the shop sees in the log, then the foreground notification goes away.
                if (decision == HeartbeatDecision.BLOCK_REVOKED || decision == HeartbeatDecision.BLOCK_EXPIRED) {
                    drainWithWakeLock()
                    refreshNotificationAsync()
                    stopSelfCleanly()
                    break
                }

                SmsDispatcher(this@SmsForwardService).recoverStaleSending(now)
                pruneRetainedBodiesIfDue(config, now)
                runInboxCatchUpIfDue(app, config, now)

                // No backend, or one we cannot reach inside the grace window: keep running, keep
                // the queue intact, and let the notification say why nothing is going out.
                if (!LicenseHeartbeatPolicy.stopsForwarding(decision)) {
                    drainWithWakeLock()
                }
                refreshNotificationAsync()
            }
        }
    }

    /**
     * Re-checks the licence against the backend when the interval is due. The interval carries a
     * jitter derived from the last successful check, so shops activated together do not all call
     * the server in the same minute, and the value stays stable across loop iterations.
     */
    private suspend fun runHeartbeatIfDue(
        app: HisnApplication,
        repo: SecurityRepository,
        license: LicenseSessionState.ActiveUser,
        nowMs: Long
    ) {
        if (license.isUngated) return
        if (!repo.isCloudBackendConfigured()) return
        val state = repo.getHeartbeatState()
        if (!LicenseHeartbeatPolicy.isDue(state, nowMs, jitteredIntervalMs(state))) return

        val result = app.cloudRepository.checkServerLicenseStatus(license.token, repo.deviceId)
        val next = result.fold(
            onSuccess = { (status, _) ->
                state.copy(
                    lastAttemptAtMs = nowMs,
                    lastSuccessAtMs = nowMs,
                    lastStatus = status,
                    consecutiveFailures = 0
                )
            },
            onFailure = {
                state.copy(lastAttemptAtMs = nowMs, consecutiveFailures = state.consecutiveFailures + 1)
            }
        )
        repo.saveHeartbeatState(next)
    }

    private fun jitteredIntervalMs(state: LicenseHeartbeatState): Long {
        val seed = ((state.lastSuccessAtMs ushr 20) and 0xFFFF).toInt()
        return LicenseHeartbeatPolicy.nextDelayMs(seed / 65536.0)
    }

    /**
     * Picks up messages that arrived while the app was not listening. The broadcast is the fast
     * path; this is the safety net for a phone that was off, a force-stop, or a permission granted
     * after the message landed.
     */
    private suspend fun runInboxCatchUpIfDue(app: HisnApplication, config: ForwardingConfig, nowMs: Long) {
        if (nowMs - lastInboxCatchUpAtMs < INBOX_CATCH_UP_INTERVAL_MS) return
        lastInboxCatchUpAtMs = nowMs
        if (!config.isForwardingEnabled || !config.isSmsSourceReady || !config.isDestinationReady) return
        runCatching {
            SmsInboxCatchUp.run(
                context = this,
                securityRepo = app.securityRepository,
                config = config,
                database = app.database,
                nowMs = nowMs
            )
        }
    }

    private suspend fun pruneRetainedBodiesIfDue(config: ForwardingConfig, nowMs: Long) {
        if (nowMs - lastPruneAtMs < PRUNE_INTERVAL_MS) return
        lastPruneAtMs = nowMs
        runCatching { SmsDispatcher(this).pruneRetainedBodies(config.bodyRetentionDays, nowMs) }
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
        val decision = LicenseHeartbeatPolicy.decide(
            repo.getHeartbeatState(),
            System.currentTimeMillis(),
            repo.isCloudBackendConfigured()
        )
        val destination = config.destinationLabel()

        val text = when {
            license !is LicenseSessionState.ActiveUser ->
                getString(R.string.service_notification_locked)
            LicenseHeartbeatPolicy.stopsForwarding(decision) ->
                LicenseHeartbeatPolicy.reasonArabic(decision)
            !config.isForwardingEnabled || !config.isReadyToForward ->
                getString(R.string.service_notification_text_paused)
            config.isNotificationSourceReady && !config.isSmsSourceReady && config.notificationCaptureAll ->
                getString(R.string.service_notification_text_notif_all, destination)
            config.isNotificationSourceReady && !config.isSmsSourceReady ->
                getString(R.string.service_notification_text_notif, config.notificationPackages.size, destination)
            config.matchMode == SectionMatchMode.ALL_SMS ->
                getString(R.string.service_notification_text_all, destination)
            else ->
                getString(
                    R.string.service_notification_text_section,
                    config.sectionName,
                    destination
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
        private const val LOOP_INTERVAL_MS = 45_000L
        private const val PRUNE_INTERVAL_MS = 60L * 60L * 1000L
        private const val INBOX_CATCH_UP_INTERVAL_MS = 5L * 60L * 1000L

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
