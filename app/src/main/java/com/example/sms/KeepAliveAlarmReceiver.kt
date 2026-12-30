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
                    // Re-arm next idle-safe wakeup before starting work.
                    schedule(context)
                    SmsWatchdogJobService.schedule(context)
                    if (config.notificationForwardingEnabled &&
                        PermissionsHelper.getSnapshot(app).notificationAccessGranted &&
                        !NotificationRelayService.isListenerConnected.value
                    ) {
                        NotificationRelayService.rebindIfNeeded(app)
                    }
                    if (config.isReadyToForward) {
                        val started = SmsForwardService.startOrKick(context)
                        if (!started) {
                            if (config.isSmsSourceReady) {
                                SmsInboxCatchUp.run(context, repo, config, app.database)
                            }
                            SmsDispatcher(context).drainQueue()
                            runCatching { AppHealthReporter.notifyIfHealthChanged(app) }
                        }
                    } else {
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
        private const val REQUEST_CODE = 7742
        private const val INTERVAL_MS = 15L * 60L * 1000L

        private fun pendingIntent(context: Context, flags: Int): PendingIntent? {
            val intent = Intent(context, KeepAliveAlarmReceiver::class.java).apply {
                action = ACTION_KEEP_ALIVE
            }
            return PendingIntent.getBroadcast(
                context,
                REQUEST_CODE,
                intent,
                flags or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun schedule(context: Context) {
            val alarmMgr = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = pendingIntent(context, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            val triggerAt = SystemClock.elapsedRealtime() + INTERVAL_MS
            runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmMgr.canScheduleExactAlarms() -> {
                        alarmMgr.setExactAndAllowWhileIdle(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAt,
                            pi
                        )
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                        alarmMgr.setAndAllowWhileIdle(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAt,
                            pi
                        )
                    }
                    else -> {
                        alarmMgr.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                    }
                }
            }
        }

        fun cancel(context: Context) {
            val alarmMgr = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = pendingIntent(context, PendingIntent.FLAG_NO_CREATE) ?: return
            runCatching {
                alarmMgr.cancel(pi)
                pi.cancel()
            }
        }
    }
}
