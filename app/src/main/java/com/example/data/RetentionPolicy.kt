package com.example.data

/**
 * How long a stored message body is kept.
 *
 * The body is what carries OTPs, amounts and names, so it lives on the phone for a short,
 * configurable window. The row itself stays: sender, section, channel, status and timestamps are
 * what the shop needs to audit delivery, and they carry no message content.
 */
object RetentionPolicy {

    const val DEFAULT_RETENTION_DAYS = 7
    const val MIN_RETENTION_DAYS = 1
    const val MAX_RETENTION_DAYS = 90

    /** Written into the body column once the window has passed, so the log still reads correctly. */
    const val REDACTED_BODY = "[حُذف النص بعد انتهاء مدة الاحتفاظ]"

    const val DAY_MS: Long = 24L * 60L * 60L * 1000L

    fun normalizedDays(days: Int): Int = days.coerceIn(MIN_RETENTION_DAYS, MAX_RETENTION_DAYS)

    fun cutoffMs(nowMs: Long, retentionDays: Int): Long =
        nowMs - normalizedDays(retentionDays) * DAY_MS

    fun isRedacted(body: String): Boolean = body.trim() == REDACTED_BODY
}
