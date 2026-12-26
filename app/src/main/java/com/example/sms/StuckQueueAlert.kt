package com.example.sms

import com.example.data.DispatchStatus
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity

/**
 * Tells her when messages are sitting in the queue instead of reaching her.
 *
 * Silence is the failure she objects to: a message that is held for the network, refused by the bot,
 * or blocked by a missing permission looks exactly like a message that never existed. So when the
 * queue is not empty for longer than a moment, one short message goes out with the count, the reason
 * the last attempt gave, and how long the oldest has been waiting.
 *
 * It is throttled on purpose: one report an hour, and never twice for the same state, so the alarm
 * itself does not become noise she learns to ignore.
 */
object StuckQueueAlert {

    /** A queue that has not cleared in this long is stuck, not merely in flight. */
    const val STUCK_AFTER_MS = 2L * 60L * 1000L

    /** At most one report an hour, however long the queue stays stuck. */
    const val REPORT_GAP_MS = 60L * 60L * 1000L

    data class Report(val count: Int, val reasonArabic: String, val oldestAgeMs: Long) {
        fun textArabic(): String = buildString {
            append("⚠️ حصن الرسائل: $count رسالة لسه ماوصلتش.")
            if (reasonArabic.isNotBlank()) append("\nالسبب: ").append(reasonArabic)
            append("\nأقدم رسالة مستنية من ")
            append(ProofPolicy.ageArabic(oldestAgeMs)).append('.')
        }
    }

    /** Whether this pass should tell her, given when it last told her. Pure, so it is tested. */
    fun shouldReport(
        queuedCount: Int,
        oldestAgeMs: Long,
        nowMs: Long,
        lastReportedAtMs: Long,
        stuckAfterMs: Long = STUCK_AFTER_MS,
        gapMs: Long = REPORT_GAP_MS
    ): Boolean {
        if (queuedCount <= 0) return false
        if (oldestAgeMs < stuckAfterMs) return false
        if (lastReportedAtMs <= 0L) return true
        val since = nowMs - lastReportedAtMs
        return since >= gapMs || since < 0L
    }

    private const val PREFS_NAME = "hisn_stuck_alert"
    private const val KEY_LAST_REPORTED = "last_reported_at"

    fun lastReportedAt(context: android.content.Context): Long =
        context.applicationContext.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
            .getLong(KEY_LAST_REPORTED, 0L)

    fun markReported(context: android.content.Context, nowMs: Long) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_REPORTED, nowMs)
            .apply()
    }

    /** Reads the queue once and builds the report, or null when there is nothing to say. */
    suspend fun inspect(dao: SmsDispatchDao, nowMs: Long): Report? {
        val count = runCatching { dao.countQueued() }.getOrDefault(0)
        if (count <= 0) return null
        val oldest: SmsDispatchEntity = runCatching { dao.oldestQueued(1).firstOrNull() }
            .getOrNull() ?: return null
        // Every hold names itself. An empty reason is the silent failure she has been objecting to:
        // a row that never got its first attempt is a fact, and it has a reason.
        val reason = oldest.errorReason.orEmpty().ifBlank {
            when (oldest.status) {
                DispatchStatus.DEFERRED -> "بانتظار عودة الشبكة — الرسالة محفوظة وهتتحاول لوحدها"
                DispatchStatus.RETRY_SCHEDULED -> "إعادة محاولة بعد فشل"
                DispatchStatus.PENDING -> "لسه ما اتحاولتش — في انتظار أول محاولة إرسال"
                else -> "سبب غير مسجل — راجع سجل الرسائل"
            }
        }
        return Report(count, reason, (nowMs - oldest.createdAtMs).coerceAtLeast(0L))
    }
}
