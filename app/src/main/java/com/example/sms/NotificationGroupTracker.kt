package com.example.sms

import java.util.concurrent.ConcurrentHashMap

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
    private const val PRUNE_THRESHOLD = 64
    private const val STALE_AFTER_MS = WINDOW_MS * 2L

    private val lastChildAtMs = ConcurrentHashMap<String, Long>()

    fun noteChild(groupKey: String, nowMs: Long) {
        lastChildAtMs[groupKey] = nowMs
        if (lastChildAtMs.size > PRUNE_THRESHOLD) {
            pruneStale(nowMs)
        }
    }

    fun shouldSkipSummary(groupKey: String, nowMs: Long): Boolean {
        val last = lastChildAtMs[groupKey] ?: return false
        val age = nowMs - last
        return age in 0 until WINDOW_MS
    }

    fun trackedCount(): Int = lastChildAtMs.size

    fun reset() {
        lastChildAtMs.clear()
    }

    private fun pruneStale(nowMs: Long) {
        val iterator = lastChildAtMs.entries.iterator()
        while (iterator.hasNext()) {
            val age = nowMs - iterator.next().value
            if (age >= STALE_AFTER_MS || age < 0L) {
                iterator.remove()
            }
        }
    }
}
