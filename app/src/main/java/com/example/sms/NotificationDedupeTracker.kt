package com.example.sms

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Duplicate guard for Android notifications that survives process death and Doze restarts.
 *
 * Android routinely re-posts the same notification (on screen wake, unread badge change, sync, or
 * group refresh) and MessagingStyle apps re-emit older lines alongside a new one. This tracker:
 * 1) Never forwards the exact same (key, contentHash) twice while that key keeps the same content
 *    within [SAME_KEY_WINDOW_MS] (24h), even if the process restarted.
 * 2) Never forwards the exact same (package, contentHash) twice within [SAME_CONTENT_WINDOW_MS]
 *    (5 minutes), even if the app replaced the notification key.
 * 3) For MessagingStyle updates on the same key, returns only newly appended lines so previous
 *    messages are not re-sent to Telegram/SMS.
 */
object NotificationDedupeTracker {

    const val SAME_CONTENT_WINDOW_MS = 5L * 60L * 1000L
    const val SAME_KEY_WINDOW_MS = 24L * 60L * 60L * 1000L
    private const val FUTURE_DRIFT_TOLERANCE_MS = 2L * 60L * 1000L
    private const val MAX_KEYS = 256
    private const val MAX_CONTENT_ENTRIES = 512
    private const val PREFS_NAME = "hisn_notif_dedupe_v1"
    private const val KEY_KEYS_JSON = "by_key"
    private const val KEY_CONTENT_JSON = "by_content"
    private const val KEY_MSG_JSON = "msg_by_key"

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
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hisn-notif-dedupe").apply { isDaemon = true }
    }
    private val generation = AtomicLong(0L)
    private val persistSeq = AtomicLong(0L)
    @Volatile private var warmed = false

    fun warm(context: Context, nowMs: Long = System.currentTimeMillis()) {
        if (warmed) return
        synchronized(this) {
            if (warmed) return
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.getString(KEY_KEYS_JSON, null)?.let { raw ->
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val k = obj.optString("k")
                        val h = obj.optString("h")
                        val w = obj.optLong("w", 0L)
                        val t = obj.optLong("t", 0L)
                        if (k.isNotEmpty() && h.isNotEmpty() && isWithinWindow(nowMs - t, SAME_KEY_WINDOW_MS)) {
                            byKey[k] = KeyState(h, w, t)
                        }
                    }
                }
                prefs.getString(KEY_CONTENT_JSON, null)?.let { raw ->
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val k = obj.optString("k")
                        val t = obj.optLong("t", 0L)
                        if (k.isNotEmpty() && isWithinWindow(nowMs - t, SAME_CONTENT_WINDOW_MS)) {
                            byContent[k] = t
                        }
                    }
                }
                prefs.getString(KEY_MSG_JSON, null)?.let { raw ->
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val k = obj.optString("k")
                        val t = obj.optLong("t", 0L)
                        val linesArr = obj.optJSONArray("l") ?: continue
                        if (k.isNotEmpty() && isWithinWindow(nowMs - t, SAME_KEY_WINDOW_MS)) {
                            val lines = List(linesArr.length()) { idx -> linesArr.optString(idx) }
                            if (lines.isNotEmpty()) {
                                messagingByKey[k] = MessagingSnapshot(lines, t)
                            }
                        }
                    }
                }
            }
            warmed = true
        }
    }

    /**
     * The conversation a MessagingStyle notification belongs to, whichever engine saw it.
     *
     * The listener keys a notification by its system key and the accessibility engine by its own
     * event key, so the two never match. The line-delta comparison therefore hangs off the
     * conversation instead: without it the listener forwards only the new line of an update and
     * the accessibility engine then forwards the whole visible list as a second message.
     */
    fun conversationKey(packageName: String, title: String, conversationTitle: String): String =
        "conv|${packageName.trim()}|${SectionMatcher.normalizeText(title)}|" +
            SectionMatcher.normalizeText(conversationTitle)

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
            val sameEvent = whenMs > 0L && previousKey.whenMs == whenMs
            if (sameEvent && isWithinWindow(age, SAME_KEY_WINDOW_MS)) {
                return true
            }
            if (isWithinWindow(age, SAME_CONTENT_WINDOW_MS)) {
                return true
            }
        }

        val contentKey = "$packageName|$contentHash"
        val previousAt = byContent[contentKey]
        if (previousAt != null) {
            val age = nowMs - previousAt
            if (isWithinWindow(age, SAME_CONTENT_WINDOW_MS)) {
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
        nowMs: Long,
        context: Context? = null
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
        if (context != null) persistAsync(context.applicationContext, nowMs)
    }

    /**
     * When a MessagingStyle notification updates on the same [notificationKey] (or shared [scopeKey]
     * across NLS and Accessibility engines), returns only the newly added lines after the
     * previously seen suffix/prefix.
     */
    fun extractNewMessagingLines(
        notificationKey: String,
        incomingLines: List<NotificationMessageExtractor.MessageLine>,
        nowMs: Long,
        scopeKey: String = ""
    ): List<NotificationMessageExtractor.MessageLine> {
        if (incomingLines.isEmpty()) return emptyList()
        val normalized = incomingLines.map { line ->
            val s = SectionMatcher.normalizeText(line.sender)
            val t = SectionMatcher.normalizeText(line.text)
            "$s|$t"
        }
        val byDirect = messagingByKey[notificationKey]
            ?.takeIf { isWithinWindow(nowMs - it.recordedAtMs, SAME_KEY_WINDOW_MS) }
        val previous = byDirect ?: scopeKey.takeIf { it.isNotBlank() }?.let { key ->
            messagingByKey[key]?.takeIf { isWithinWindow(nowMs - it.recordedAtMs, SAME_KEY_WINDOW_MS) }
        }
        if (previous != null) {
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
        nowMs: Long,
        context: Context? = null,
        scopeKey: String = ""
    ) {
        if (incomingLines.isEmpty()) return
        val normalized = incomingLines.map { line ->
            "${SectionMatcher.normalizeText(line.sender)}|${SectionMatcher.normalizeText(line.text)}"
        }
        val snapshot = MessagingSnapshot(normalized, nowMs)
        messagingByKey[notificationKey] = snapshot
        if (scopeKey.isNotBlank() && scopeKey != notificationKey) {
            messagingByKey[scopeKey] = snapshot
        }
        if (messagingByKey.size > MAX_KEYS) {
            pruneMessaging(nowMs)
        }
        if (context != null) persistAsync(context.applicationContext, nowMs)
    }

    fun reset(context: Context? = null) {
        generation.incrementAndGet()
        byKey.clear()
        byContent.clear()
        messagingByKey.clear()
        warmed = false
        if (context != null) {
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .apply()
            }
        }
    }

    private fun persistAsync(appContext: Context, nowMs: Long) {
        val gen = generation.get()
        val seq = persistSeq.incrementAndGet()
        ioExecutor.execute {
            if (generation.get() != gen || persistSeq.get() != seq) return@execute
            val keysSnapshot = byKey.entries
                .filter { isWithinWindow(nowMs - it.value.recordedAtMs, SAME_KEY_WINDOW_MS) }
                .sortedByDescending { it.value.recordedAtMs }
                .take(MAX_KEYS)
            val contentSnapshot = byContent.entries
                .filter { isWithinWindow(nowMs - it.value, SAME_CONTENT_WINDOW_MS) }
                .sortedByDescending { it.value }
                .take(MAX_CONTENT_ENTRIES)
            val msgSnapshot = messagingByKey.entries
                .filter { isWithinWindow(nowMs - it.value.recordedAtMs, SAME_KEY_WINDOW_MS) }
                .sortedByDescending { it.value.recordedAtMs }
                .take(MAX_KEYS)
            runCatching {
                val keysJson = JSONArray()
                keysSnapshot.forEach { (k, v) ->
                    keysJson.put(
                        JSONObject()
                            .put("k", k)
                            .put("h", v.contentHash)
                            .put("w", v.whenMs)
                            .put("t", v.recordedAtMs)
                    )
                }
                val contentJson = JSONArray()
                contentSnapshot.forEach { (k, t) ->
                    contentJson.put(JSONObject().put("k", k).put("t", t))
                }
                val msgJson = JSONArray()
                msgSnapshot.forEach { (k, v) ->
                    val linesArr = JSONArray()
                    v.lines.takeLast(30).forEach { linesArr.put(it) }
                    msgJson.put(JSONObject().put("k", k).put("t", v.recordedAtMs).put("l", linesArr))
                }
                appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_KEYS_JSON, keysJson.toString())
                    .putString(KEY_CONTENT_JSON, contentJson.toString())
                    .putString(KEY_MSG_JSON, msgJson.toString())
                    .apply()
            }
        }
    }

    private fun isWithinWindow(ageMs: Long, windowMs: Long): Boolean =
        ageMs in -FUTURE_DRIFT_TOLERANCE_MS until windowMs

    private fun pruneKeys(nowMs: Long) {
        val it = byKey.entries.iterator()
        while (it.hasNext()) {
            val age = nowMs - it.next().value.recordedAtMs
            if (!isWithinWindow(age, SAME_KEY_WINDOW_MS)) it.remove()
        }
        if (byKey.size > MAX_KEYS) {
            val overflow = byKey.entries
                .sortedBy { it.value.recordedAtMs }
                .take(byKey.size - MAX_KEYS)
            overflow.forEach { byKey.remove(it.key) }
        }
    }

    private fun pruneContent(nowMs: Long) {
        val it = byContent.entries.iterator()
        while (it.hasNext()) {
            val age = nowMs - it.next().value
            if (!isWithinWindow(age, SAME_CONTENT_WINDOW_MS)) it.remove()
        }
        if (byContent.size > MAX_CONTENT_ENTRIES) {
            val overflow = byContent.entries
                .sortedBy { it.value }
                .take(byContent.size - MAX_CONTENT_ENTRIES)
            overflow.forEach { byContent.remove(it.key) }
        }
    }

    private fun pruneMessaging(nowMs: Long) {
        val it = messagingByKey.entries.iterator()
        while (it.hasNext()) {
            val age = nowMs - it.next().value.recordedAtMs
            if (!isWithinWindow(age, SAME_KEY_WINDOW_MS)) it.remove()
        }
        if (messagingByKey.size > MAX_KEYS) {
            val overflow = messagingByKey.entries
                .sortedBy { it.value.recordedAtMs }
                .take(messagingByKey.size - MAX_KEYS)
            overflow.forEach { messagingByKey.remove(it.key) }
        }
    }
}
