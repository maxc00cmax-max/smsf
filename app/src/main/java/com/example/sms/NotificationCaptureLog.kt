package com.example.sms

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last notifications the listener saw, each with the reason it was or was not forwarded.
 *
 * This is the answer to "the message never arrived and I cannot tell why". It is deliberately small
 * and bounded, and it holds the same title the notification showed, because a log that hides the
 * text cannot explain anything.
 */
object NotificationCaptureLog {

    private const val PREFS_NAME = "hisn_capture_log"
    private const val KEY_ENTRIES = "entries"

    const val MAX_ENTRIES = 30

    private val _entries = MutableStateFlow<List<CaptureDecision>>(emptyList())
    val entries: StateFlow<List<CaptureDecision>> = _entries.asStateFlow()

    @Volatile
    private var warmed = false
    private val warmLock = Any()
    private val generation = java.util.concurrent.atomic.AtomicLong(0L)
    private val persistExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hisn-capture-log").apply { isDaemon = true }
    }

    /** Loads what was persisted, once. Safe to call from any thread, on any screen. */
    fun warm(context: Context) {
        if (warmed) return
        synchronized(warmLock) {
            if (warmed) return
            val raw = prefs(context).getString(KEY_ENTRIES, null).orEmpty()
            _entries.value = decode(raw)
            warmed = true
        }
    }

    fun record(context: Context, decision: CaptureDecision) {
        warm(context)
        val updated: List<CaptureDecision>
        val gen: Long
        synchronized(warmLock) {
            val next = prepend(_entries.value, decision)
            _entries.value = next
            updated = next
            gen = generation.get()
        }
        val appCtx = context.applicationContext
        persistExecutor.execute {
            if (generation.get() != gen) return@execute
            runCatching {
                prefs(appCtx).edit().putString(KEY_ENTRIES, encode(updated)).apply()
            }
        }
    }

    fun clear(context: Context) {
        synchronized(warmLock) {
            generation.incrementAndGet()
            _entries.value = emptyList()
        }
        val appCtx = context.applicationContext
        persistExecutor.execute {
            runCatching {
                prefs(appCtx).edit().remove(KEY_ENTRIES).apply()
            }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Newest first, oldest dropped. Pure, so the bound is tested without a device. */
    fun prepend(existing: List<CaptureDecision>, decision: CaptureDecision): List<CaptureDecision> =
        (listOf(decision) + existing).take(MAX_ENTRIES)

    fun encode(entries: List<CaptureDecision>): String {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("package", entry.packageName)
                    .put("label", entry.appLabel)
                    .put("title", entry.title)
                    .put("outcome", entry.outcome.name)
                    .put("detail", entry.detail)
                    .put("at", entry.timestampMs)
                    .put("body", entry.body)
            )
        }
        return array.toString()
    }

    fun decode(raw: String): List<CaptureDecision> {
        if (raw.isBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val decoded = ArrayList<CaptureDecision>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val outcome = CaptureOutcome.entries.firstOrNull { it.name == item.optString("outcome") }
                ?: continue
            decoded.add(
                CaptureDecision(
                    packageName = item.optString("package"),
                    appLabel = item.optString("label"),
                    title = item.optString("title"),
                    outcome = outcome,
                    detail = item.optString("detail"),
                    timestampMs = item.optLong("at", 0L),
                    body = item.optString("body")
                )
            )
        }
        return decoded.take(MAX_ENTRIES)
    }
}
