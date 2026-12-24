package com.example.sms

import java.util.concurrent.ConcurrentHashMap

/**
 * Pure, bounded duplicate guard for Android notifications.
 *
 * Android routinely re-posts the same notification (on screen wake, unread badge change, sync, or
 * group refresh) and MessagingStyle apps re-emit older lines alongside a new one. This tracker:
 * 1) Never forwards the exact same (key, contentHash) twice while that key keeps the same content
 *    within [SAME_KEY_WINDOW_MS] (24h).
 * 2) Never forwards the exact same (package, contentHash) twice within [SAME_CONTENT_WINDOW_MS]
 *    (5 minutes), even if the app replaced the notification key.
 * 3) For MessagingStyle updates on the same key, returns only newly appended lines so previous
 *    messages are not re-sent to Telegram/SMS.
 */
object NotificationDedupeTracker {

    const val SAME_CONTENT_WINDOW_MS = 5L * 60L * 1000L
    const val SAME_KEY_WINDOW_MS = 24L * 60L * 60L * 1000L
    private const val MAX_KEYS = 256
    private const val MAX_CONTENT_ENTRIES = 512

    private data class KeyState(
        val contentHash: String,
        val whenMs: Long,
        val recordedAtMs: Long
    )

    private data class MessagingSnapshot(
        val lines: List<String>,
        val recordedAtMs: Long
    )

    private val byKey = ConcurrentHashMap<String, KeyState>()
    private val byContent = ConcurrentHashMap<String, Long>()
    private val messagingByKey = ConcurrentHashMap<String, MessagingSnapshot>()

    fun isDuplicate(
        notificationKey: String,
        packageName: String,
        contentHash: String,
        whenMs: Long,
        nowMs: Long
    ): Boolean {
        if (contentHash.isBlank()) return false

        val previousKey = byKey[notificationKey]
        if (previousKey != null && previousKey.contentHash == contentHash) {
            val age = nowMs - previousKey.recordedAtMs
            val sameEvent = whenMs <= 0L || previousKey.whenMs == whenMs
            if (sameEvent && age in 0L until SAME_KEY_WINDOW_MS) {
                return true
            }
            if (age in 0L until SAME_CONTENT_WINDOW_MS) {
                return true
            }
        }

        val contentKey = "$packageName|$contentHash"
        val previousAt = byContent[contentKey]
        if (previousAt != null) {
            val age = nowMs - previousAt
            if (age in 0L until SAME_CONTENT_WINDOW_MS) {
                return true
            }
        }

        return false
    }

    fun recordForwarded(
        notificationKey: String,
        packageName: String,
        contentHash: String,
        whenMs: Long,
        nowMs: Long
    ) {
        if (contentHash.isBlank()) return
        byKey[notificationKey] = KeyState(
            contentHash = contentHash,
            whenMs = whenMs,
            recordedAtMs = nowMs
        )
        byContent["$packageName|$contentHash"] = nowMs
        if (byKey.size > MAX_KEYS) pruneKeys(nowMs)
        if (byContent.size > MAX_CONTENT_ENTRIES) pruneContent(nowMs)
    }

    /**
     * When a MessagingStyle notification updates on the same [notificationKey], returns only the
     * newly added lines after the previously seen suffix/prefix. If the list is completely fresh
     * (or unchanged), returns [incomingLines] for fresh lists or empty list when nothing is new.
     */
    fun extractNewMessagingLines(
        notificationKey: String,
        incomingLines: List<NotificationMessageExtractor.MessageLine>,
        nowMs: Long
    ): List<NotificationMessageExtractor.MessageLine> {
        if (incomingLines.isEmpty()) return emptyList()
        val normalized = incomingLines.map { line ->
            val s = SectionMatcher.normalizeText(line.sender)
            val t = SectionMatcher.normalizeText(line.text)
            "$s|$t"
        }
        val previous = messagingByKey[notificationKey]
        if (previous != null && (nowMs - previous.recordedAtMs) in 0L until SAME_KEY_WINDOW_MS) {
            val prevLines = previous.lines
            if (prevLines == normalized) {
                return emptyList()
            }
            // Check overlap where tail of prevLines matches head of normalized (scrolling window)
            val maxOverlap = minOf(prevLines.size, normalized.size)
            for (overlap in maxOverlap downTo 1) {
                val tailMatches = (0 until overlap).all { idx ->
                    prevLines[prevLines.size - overlap + idx] == normalized[idx]
                }
                if (tailMatches) {
                    return incomingLines.subList(overlap, incomingLines.size)
                }
            }
        }
        return incomingLines
    }

    fun recordMessagingLines(
        notificationKey: String,
        incomingLines: List<NotificationMessageExtractor.MessageLine>,
        nowMs: Long
    ) {
        if (incomingLines.isEmpty()) return
        val normalized = incomingLines.map { line ->
            "${SectionMatcher.normalizeText(line.sender)}|${SectionMatcher.normalizeText(line.text)}"
        }
        messagingByKey[notificationKey] = MessagingSnapshot(normalized, nowMs)
        if (messagingByKey.size > MAX_KEYS) {
            val it = messagingByKey.entries.iterator()
            while (it.hasNext()) {
                val age = nowMs - it.next().value.recordedAtMs
                if (age >= SAME_KEY_WINDOW_MS || age < 0L) it.remove()
            }
        }
    }

    fun reset() {
        byKey.clear()
        byContent.clear()
        messagingByKey.clear()
    }

    private fun pruneKeys(nowMs: Long) {
        val it = byKey.entries.iterator()
        while (it.hasNext()) {
            val age = nowMs - it.next().value.recordedAtMs
            if (age >= SAME_KEY_WINDOW_MS || age < 0L) it.remove()
        }
    }

    private fun pruneContent(nowMs: Long) {
        val it = byContent.entries.iterator()
        while (it.hasNext()) {
            val age = nowMs - it.next().value
            if (age >= SAME_CONTENT_WINDOW_MS || age < 0L) it.remove()
        }
    }
}
