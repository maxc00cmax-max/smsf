package com.example.sms

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Readable operational event log for failures, automatic recoveries, and network/VPN transitions.
 *
 * Stored separately from the message queue so zero Room schema migration is needed, and every
 * entry is sanitized so stack traces, `Input(...)`, or `{{...}}` never appear on screen.
 */
object OperationalEventLog {

    enum class Kind { FAILURE, RECOVERY, INFO }

    data class Entry(
        val timestampMs: Long,
        val kind: Kind,
        val event: String,
        val reason: String,
        val resolution: String = ""
    )

    data class DailySummary(
        val failedToday: Int,
        val autoResolvedToday: Int,
        val pendingCount: Int,
        val statusLabel: String
    )

    private const val PREFS_NAME = "hisn_operational_log_v1"
    private const val KEY_ENTRIES = "entries"
    const val MAX_ENTRIES = 200

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    @Volatile private var warmed = false
    private val lock = Any()
    private val writeSeq = AtomicLong(0L)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hisn-event-log").apply { isDaemon = true }
    }

    fun warm(context: Context) {
        if (warmed) return
        synchronized(lock) {
            if (warmed) return
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ENTRIES, null)
                .orEmpty()
            _entries.value = decode(raw)
            warmed = true
        }
    }

    fun record(
        context: Context,
        kind: Kind,
        event: String,
        reason: String,
        resolution: String = "",
        nowMs: Long = System.currentTimeMillis()
    ) {
        warm(context)
        val clean = Entry(
            timestampMs = nowMs,
            kind = kind,
            event = BotPoolCoordinator.sanitizeForUser(event),
            reason = BotPoolCoordinator.sanitizeForUser(reason),
            resolution = if (resolution.isBlank()) "" else BotPoolCoordinator.sanitizeForUser(resolution)
        )
        val seq = synchronized(lock) {
            _entries.value = (listOf(clean) + _entries.value).take(MAX_ENTRIES)
            writeSeq.incrementAndGet()
        }
        val appCtx = context.applicationContext
        executor.execute {
            if (seq != writeSeq.get()) return@execute
            val latest = synchronized(lock) { _entries.value }
            runCatching {
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_ENTRIES, encode(latest))
                    .apply()
            }
        }
    }

    fun summarizeToday(
        all: List<Entry>,
        pendingCount: Int,
        nowMs: Long = System.currentTimeMillis()
    ): DailySummary {
        val dayStart = startOfDayMs(nowMs)
        var failed = 0
        var resolved = 0
        for (entry in all) {
            if (entry.timestampMs < dayStart) continue
            when (entry.kind) {
                Kind.FAILURE -> failed++
                Kind.RECOVERY -> resolved++
                Kind.INFO -> Unit
            }
        }
        val status = when {
            pendingCount > 0 -> "يوجد $pendingCount رسالة بالانتظار"
            failed > resolved -> "آخر حالة: يوجد خطأ يحتاج متابعة"
            else -> "يعمل بشكل طبيعي"
        }
        return DailySummary(
            failedToday = failed,
            autoResolvedToday = resolved,
            pendingCount = pendingCount,
            statusLabel = status
        )
    }

    fun formatTime(epochMs: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(epochMs))

    private fun startOfDayMs(nowMs: Long): Long = Calendar.getInstance().apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    internal fun encode(list: List<Entry>): String {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("t", e.timestampMs)
                    .put("k", e.kind.name)
                    .put("e", e.event)
                    .put("r", e.reason)
                    .put("s", e.resolution)
            )
        }
        return arr.toString()
    }

    internal fun decode(raw: String): List<Entry> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val kind = Kind.entries.firstOrNull { it.name == obj.optString("k") } ?: continue
            out += Entry(
                timestampMs = obj.optLong("t", 0L),
                kind = kind,
                event = obj.optString("e"),
                reason = obj.optString("r"),
                resolution = obj.optString("s")
            )
        }
        return out.take(MAX_ENTRIES)
    }
}
