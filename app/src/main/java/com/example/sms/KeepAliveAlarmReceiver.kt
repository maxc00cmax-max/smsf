package com.example.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.example.HisnApplication
import com.example.data.LicenseSessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Doze-aware backup heartbeat using [AlarmManager.setAndAllowWhileIdle] (no special alarm
 * permission required). Works alongside [SmsWatchdogJobService] so forwarding and notification
 * listening recover automatically even when the screen stays locked for hours.
 */
class KeepAliveAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        FrameworkCallbackGuard.guard { onKeepAliveCallback(context, intent) }
    }

    private fun onKeepAliveCallback(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_KEEP_ALIVE) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? HisnApplication ?: return@launch
                val repo = app.securityRepository
                val expiryMessage = com.example.data.OfflineExpiryEnforcer(
                    edition = com.example.security.OfflineEditionStore(app.vault),
                    currentConfig = { repo.getForwardingConfig() },
                    saveConfig = { repo.saveForwardingConfig(it, com.example.data.SaveOrigin.INTERNAL) }
                ).enforce()
                if (expiryMessage != null) {
                    runCatching { AppHealthReporter.notifyPoolsOnce(app, expiryMessage) }
                }
                val license = repo.evaluateActiveLicense()
                val audit = repo.runSecurityAudit()
                val config = repo.getForwardingConfig()

                if (license is LicenseSessionState.ActiveUser &&
                    !audit.hasCriticalThreat &&
                    config.isForwardingEnabled
                ) {
                    val isFastRecovery = intent.getBooleanExtra(EXTRA_FAST_RECOVERY, false)
                    // Re-arm next idle-safe wakeup before starting work.
                    schedule(context)
                    SmsWatchdogJobService.schedule(context)
                    val accessGranted = PermissionsHelper.getSnapshot(app).notificationAccessGranted
                    val listenerRequired = config.notificationForwardingEnabled && accessGranted
                    var listenerConnected = !listenerRequired || NotificationRelayService.isEffectivelyConnected()
                    if (!listenerConnected) {
                        listenerConnected = NotificationRelayService.ensureConnectedAndWait(
                            context = app,
                            maxWaitMs = 3_500L,
                            allowComponentReset = true
                        )
                    }
                    var serviceStarted = true
                    if (config.isReadyToForward) {
                        serviceStarted = SmsForwardService.startOrKick(context)
                        if (!serviceStarted) {
                            if (config.isSmsSourceReady) {
                                SmsInboxCatchUp.run(context, repo, config, app.database)
                            }
                            SmsDispatcher(context).drainQueue()
                        }
                    }
                    if (!serviceStarted || !listenerConnected || !config.isReadyToForward || isFastRecovery) {
                        runCatching { AppHealthReporter.notifyIfHealthChanged(app) }
                    }
                } else {
                    cancel(context)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                // Keep receiver resilient on OEM alarm quirks, and say so on the diagnostics
                // channel: a keep-alive that keeps failing is otherwise invisible.
                DiagnosticsReporter.report("keep_alive", t)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_KEEP_ALIVE = "com.example.action.HISN_KEEP_ALIVE"
        const val EXTRA_FAST_RECOVERY = "extra_fast_recovery"
        private const val REQUEST_CODE = 7742
        private const val REQUEST_CODE_SOON = 7743
        private const val INTERVAL_MS = 15L * 60L * 1000L

        private fun pendingIntent(
            context: Context,
            flags: Int,
            requestCode: Int = REQUEST_CODE,
            fastRecovery: Boolean = false
        ): PendingIntent? {
            val intent = Intent(context, KeepAliveAlarmReceiver::class.java).apply {
                action = ACTION_KEEP_ALIVE
                if (fastRecovery) putExtra(EXTRA_FAST_RECOVERY, true)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                flags or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun setAlarmAt(context: Context, triggerAtElapsedMs: Long, pi: PendingIntent) {
            val alarmMgr = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmMgr.canScheduleExactAlarms() -> {
                        alarmMgr.setExactAndAllowWhileIdle(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAtElapsedMs,
                            pi
                        )
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                        alarmMgr.setAndAllowWhileIdle(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAtElapsedMs,
                            pi
                        )
                    }
                    else -> {
                        alarmMgr.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsedMs, pi)
                    }
                }
            }
        }

        fun schedule(context: Context) {
            val pi = pendingIntent(context, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            setAlarmAt(context, SystemClock.elapsedRealtime() + INTERVAL_MS, pi)
        }

        /**
         * One-shot fast recovery alarm used when the OS destroys the forwarding service, drops
         * the notification listener, or removes the task from recents. Uses a dedicated request
         * code so it never overwrites the 15-minute heartbeat.
         */
        fun scheduleSoon(context: Context, delayMs: Long = 6_000L) {
            val pi = pendingIntent(
                context = context,
                flags = PendingIntent.FLAG_UPDATE_CURRENT,
                requestCode = REQUEST_CODE_SOON,
                fastRecovery = true
            ) ?: return
            setAlarmAt(context, SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(1_500L), pi)
        }

        fun cancel(context: Context) {
            val alarmMgr = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            listOf(REQUEST_CODE to false, REQUEST_CODE_SOON to true).forEach { (code, fast) ->
                val pi = pendingIntent(context, PendingIntent.FLAG_NO_CREATE, code, fast) ?: return@forEach
                runCatching {
                    alarmMgr.cancel(pi)
                    pi.cancel()
                }
            }
        }
    }
}
