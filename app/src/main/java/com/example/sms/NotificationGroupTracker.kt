package com.example.sms

/**
 * Keeps a grouped notification from being forwarded twice, without ever losing it.
 *
 * Android posts the children of a group separately and then a summary that usually repeats them.
 * Dropping summaries outright, which is what the app used to do, loses the message when an app
 * posts only the summary. So children are always captured, and a summary is captured only when
 * nothing from that group was captured in the last window: either the app sent only the summary,
 * and it goes out, or the children already went, and the summary is redundant.
 */
object NotificationGroupTracker {

    const val WINDOW_MS = 30_000L

    private val lastChildAtMs = HashMap<String, Long>()

    fun noteChild(groupKey: String, nowMs: Long) {
        lastChildAtMs[groupKey] = nowMs
    }

    fun shouldSkipSummary(groupKey: String, nowMs: Long): Boolean {
        val last = lastChildAtMs[groupKey] ?: return false
        val age = nowMs - last
        return age in 0 until WINDOW_MS
    }

    fun reset() {
        lastChildAtMs.clear()
    }
}
