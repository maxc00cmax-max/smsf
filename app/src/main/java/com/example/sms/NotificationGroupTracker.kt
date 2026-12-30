package com.example.sms

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps a grouped notification from being forwarded twice, without ever losing it.
 *
 * Android posts the children of a group separately and then a summary that usually repeats them.
 * Dropping summaries outright loses the message when an app posts only the summary. So children
 * are always captured, and a summary is skipped when either a child from the same group arrived
 * inside [WINDOW_MS] OR the summary body repeats a recently captured child's normalized text.
 */
object NotificationGroupTracker {

    const val WINDOW_MS = 30_000L
    const val TEXT_MATCH_WINDOW_MS = 5L * 60L * 1000L
    private const val PRUNE_THRESHOLD = 64
    private const val STALE_AFTER_MS = TEXT_MATCH_WINDOW_MS
    private const val MIN_CHILD_MATCH_CHARS = 8
    private const val MAX_TEXTS_PER_GROUP = 12

    private val lastChildAtMs = ConcurrentHashMap<String, Long>()
    private val recentChildTexts = ConcurrentHashMap<String, List<Pair<String, Long>>>()

    fun noteChild(groupKey: String, nowMs: Long, childText: String = "") {
        lastChildAtMs[groupKey] = nowMs
        val normalized = normalize(childText)
        if (normalized.length >= MIN_CHILD_MATCH_CHARS) {
            recentChildTexts.compute(groupKey) { _, existing ->
                val fresh = existing.orEmpty().filter { nowMs - it.second in 0 until STALE_AFTER_MS }
                (fresh + (normalized to nowMs)).takeLast(MAX_TEXTS_PER_GROUP)
            }
        }
        if (lastChildAtMs.size > PRUNE_THRESHOLD) {
            pruneStale(nowMs)
        }
    }

    fun shouldSkipSummary(groupKey: String, nowMs: Long): Boolean =
        shouldSkipSummary(groupKey, summaryText = "", nowMs = nowMs)

    fun shouldSkipSummary(groupKey: String, summaryText: String, nowMs: Long): Boolean {
        val normalizedSummary = normalize(summaryText)
        val texts = recentChildTexts[groupKey].orEmpty()
            .filter { (nowMs - it.second) in 0 until TEXT_MATCH_WINDOW_MS }
        if (normalizedSummary.length >= MIN_CHILD_MATCH_CHARS) {
            if (texts.any { (child, _) -> normalizedSummary.contains(child) || child.contains(normalizedSummary) }) {
                return true
            }
            if (texts.isNotEmpty()) {
                return false
            }
        }
        val last = lastChildAtMs[groupKey]
        if (last != null) {
            val age = nowMs - last
            if (age in 0 until WINDOW_MS) return true
        }
        return false
    }

    fun trackedCount(): Int = lastChildAtMs.size

    fun reset() {
        lastChildAtMs.clear()
        recentChildTexts.clear()
    }

    private fun normalize(raw: String): String =
        raw.replace(com.example.core.TextPatterns.WHITESPACE, " ").trim().lowercase(Locale.ROOT)

    private fun pruneStale(nowMs: Long) {
        val iterator = lastChildAtMs.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val age = nowMs - entry.value
            if (age >= STALE_AFTER_MS || age < 0L) {
                iterator.remove()
                recentChildTexts.remove(entry.key)
            }
        }
    }
}
