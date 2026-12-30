package com.example.sms

import android.content.Context
import com.example.HisnApplication
import com.example.data.LicenseSessionState
import com.example.data.channel.TelegramBotHttpTransport
import com.example.data.channel.TelegramChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Handles the Telegram bot's smart "Wake / Status" button.
 *
 * When the bot or background pipeline has drifted to sleep (stale heartbeat, disconnected
 * notification listener, deferred messages waiting on network, or stale Telegram sockets),
 * this wakes every recoverable component immediately and reports what was restarted.
 * When everything is already awake and healthy, it replies with a crisp live status snapshot.
 */
object BotWakeController {

    const val STALE_HEARTBEAT_MS = 3L * 60L * 1000L

    @Volatile
    private var lastServiceHeartbeatMs: Long = 0L

    fun recordServiceHeartbeat(nowMs: Long = System.currentTimeMillis()) {
        lastServiceHeartbeatMs = nowMs
    }

    internal fun resetForTest() {
        lastServiceHeartbeatMs = 0L
    }

    fun isHeartbeatStale(nowMs: Long, lastHeartbeatMs: Long = lastServiceHeartbeatMs): Boolean =
        lastHeartbeatMs > 0L && (nowMs - lastHeartbeatMs) >= STALE_HEARTBEAT_MS

    fun needsListenerRebind(
        forwardingEnabled: Boolean,
        notificationForwardingEnabled: Boolean,
        notificationAccessGranted: Boolean,
        listenerConnected: Boolean
    ): Boolean = forwardingEnabled &&
        notificationForwardingEnabled &&
        notificationAccessGranted &&
        !listenerConnected

    fun formatWakeReport(
        actionsTaken: List<String>,
        snapshot: AppHealthReporter.HealthSnapshot
    ): String = buildString {
        when {
            actionsTaken.isNotEmpty() -> {
                append("🔔 تم تنشيط البوت والتطبيق بنجاح!\n")
                actionsTaken.forEach { action -> append("• $action\n") }
                append("\n")
            }
            snapshot.isHealthy -> {
                append("🟢 البوت والتطبيق صاحيان ويعملان الآن بشكل طبيعي\n\n")
            }
            else -> {
                append("🟡 البوت صاحٍ واستجاب للأمر — لكن توجد ملاحظات تحتاج مراجعة\n\n")
            }
        }
        append(snapshot.reportArabic)
    }

    suspend fun wakeAndBuildReport(
        context: Context,
        onDrainRequested: () -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        val app = context.applicationContext as HisnApplication
        val repo = app.securityRepository
        val dao = app.database.smsDispatchDao()
        val nowMs = System.currentTimeMillis()
        val actions = mutableListOf<String>()

        val config = repo.getForwardingConfig()
        val license = runCatching { repo.evaluateActiveLicense() }.getOrNull()
        val audit = runCatching { repo.runSecurityAudit() }.getOrNull()
        val perms = PermissionsHelper.getSnapshot(app)
        val evidence = EvidenceLedger.snapshot(app)
        val canRun = license is LicenseSessionState.ActiveUser && audit?.hasCriticalThreat != true

        if (canRun && config.isForwardingEnabled) {
            if (isHeartbeatStale(nowMs)) {
                SmsWatchdogJobService.schedule(app)
                KeepAliveAlarmReceiver.schedule(app)
                actions += "إعادة إيقاظ خدمة الخلفية وتجديد مؤقتات المراقبة"
            } else {
                // Keep idle-safe monitors armed quietly.
                runCatching { SmsWatchdogJobService.schedule(app) }
                runCatching { KeepAliveAlarmReceiver.schedule(app) }
            }

            val listenerConnected = NotificationRelayService.isEffectivelyConnected()
            if (needsListenerRebind(
                    forwardingEnabled = config.isForwardingEnabled,
                    notificationForwardingEnabled = config.notificationForwardingEnabled,
                    notificationAccessGranted = perms.notificationAccessGranted,
                    listenerConnected = listenerConnected
                )
            ) {
                val reconnected = NotificationRelayService.ensureConnectedAndWait(
                    context = app,
                    maxWaitMs = 4_000L,
                    allowComponentReset = true
                )
                actions += if (reconnected) {
                    "تم إعادة ربط قارئ الإشعارات بنجاح"
                } else {
                    "تمت محاولة إعادة ربط قارئ الإشعارات تلقائياً (بانتظار استجابة النظام)"
                }
            } else if (config.notificationForwardingEnabled && perms.notificationAccessGranted) {
                NotificationRelayService.sweepIfConnected()
            }

            val wokenDeferred = runCatching { dao.wakeDeferredForNetwork(nowMs) }.getOrDefault(0)
            val queuedCount = runCatching { dao.countQueued() }.getOrDefault(0)
            val hasRecentSendFailure = evidence.sendFailureAtMs > evidence.sendSuccessAtMs

            if (wokenDeferred > 0) {
                actions += "تنشيط $wokenDeferred رسالة كانت منتظرة وإعادة إرسالها"
            }
            if (hasRecentSendFailure || wokenDeferred > 0) {
                TelegramChannel.evictConnections()
                TelegramBotHttpTransport.evictConnections()
                actions += "تجديد اتصالات الشبكة وتليجرام"
            }
            if (wokenDeferred > 0 || queuedCount > 0) {
                if (wokenDeferred == 0) {
                    actions += "تحفيز طابور الإرسال ($queuedCount رسالة بالانتظار)"
                }
                onDrainRequested()
            }
        }

        recordServiceHeartbeat(nowMs)
        val snapshot = AppHealthReporter.buildLiveSnapshot(app)
        formatWakeReport(actions, snapshot)
    }
}
