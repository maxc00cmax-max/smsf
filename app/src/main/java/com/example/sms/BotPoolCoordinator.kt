package com.example.sms

import com.example.core.IcuRegex
import com.example.data.DispatchDestination
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coordinates Telegram bot health, per-chat round-robin rotation, automatic failover, circuit
 * breaking, and sanitized user-facing failure alerts without adding any external dependency or
 * database migration.
 *
 * Rules:
 * - Multiple enabled bots bound to the same chatId share one round-robin pool so every message
 *   lands on ONE bot only.
 * - A bot that hits Telegram's rate limit cools down for retryAfterMs and is skipped automatically.
 * - A bot with 3 transient failures inside 10 minutes opens its circuit for 30 minutes and is
 *   skipped automatically until half-open retry or settings save.
 * - A bot with a permanent failure (token rejected, blocked, removed) is marked unavailable until
 *   settings change or a manual send succeeds.
 * - Every alert message is sanitized so raw object dumps, `Input(...)`, or `{{...}}` never leak.
 */
class BotPoolCoordinator {

    data class BotHealth(
        val botId: String,
        val consecutiveFailures: Int = 0,
        val failureTimestampsMs: List<Long> = emptyList(),
        val openUntilMs: Long = 0L,
        val permanentlyDisabled: Boolean = false,
        val lastReason: String = "",
        val lastFailureAtMs: Long = 0L,
        val lastAlertAtMs: Long = 0L
    ) {
        fun isAvailable(nowMs: Long): Boolean =
            !permanentlyDisabled && nowMs >= openUntilMs
    }

    private val healthByBotId = ConcurrentHashMap<String, BotHealth>()
    private val roundRobinByChat = ConcurrentHashMap<String, AtomicInteger>()
    private val lastAlertKeyAtMs = ConcurrentHashMap<String, Long>()
    @Volatile private var cursorReader: ((String) -> Int)? = null
    @Volatile private var cursorWriter: ((String, Int) -> Unit)? = null

    /** Attaches optional persistent storage for per-pool round-robin cursors across process restarts. */
    fun attachCursorStore(read: (String) -> Int, write: (String, Int) -> Unit) {
        cursorReader = read
        cursorWriter = write
    }

    /** Persists round-robin pool indexes in lightweight SharedPreferences on Android. */
    fun attachPersistence(context: android.content.Context) {
        val prefs = context.applicationContext.getSharedPreferences(CURSOR_PREFS_NAME, android.content.Context.MODE_PRIVATE)
        attachCursorStore(
            read = { key -> prefs.getInt(key, 0) },
            write = { key, value -> prefs.edit().putInt(key, value).apply() }
        )
    }

    private fun nextRoundRobinIndex(chatKey: String, poolSize: Int): Int {
        val counter = roundRobinByChat.getOrPut(chatKey) {
            AtomicInteger(cursorReader?.invoke(chatKey) ?: 0)
        }
        val raw = counter.getAndIncrement()
        val nextStored = (raw + 1) and 0x3FFFFFFF
        if (raw >= 0x3FFFFFFF) {
            counter.compareAndSet(raw + 1, nextStored)
        }
        cursorWriter?.invoke(chatKey, nextStored)
        return Math.floorMod(raw, poolSize)
    }

    /**
     * Orders candidate bots sharing the same [chatId] in circular round-robin sequence, putting
     * currently healthy bots first and any temporarily cooling bots after them as a last-resort
     * failover fallback if every healthy bot fails. Healthy bots are filtered BEFORE applying the
     * modulo so disabling or cooling down some bots never double-loads one remaining bot. If every
     * bot is temporarily cooling down, the one closest to expiry is tried first. Permanently
     * disabled bots are tried last only when no healthy or cooling bot exists.
     */
    fun orderedCandidates(
        candidates: List<DispatchDestination>,
        chatId: String,
        nowMs: Long
    ): List<DispatchDestination> {
        if (candidates.size <= 1) return candidates
        val chatKey = chatId.trim()
        val stable = candidates.sortedBy { it.id }
        val healthyPool = stable.filter { isAvailable(it.id, nowMs) }
        val cooling = stable.filter {
            val h = healthByBotId[it.id]
            h != null && !h.permanentlyDisabled && nowMs < h.openUntilMs
        }.sortedBy { healthByBotId[it.id]?.openUntilMs ?: Long.MAX_VALUE }
        if (healthyPool.isNotEmpty()) {
            val start = nextRoundRobinIndex(chatKey, healthyPool.size)
            val orderedHealthy = List(healthyPool.size) { offset -> healthyPool[(start + offset) % healthyPool.size] }
            return if (cooling.isEmpty()) orderedHealthy else orderedHealthy + cooling
        }
        if (cooling.isNotEmpty()) return cooling
        val start = nextRoundRobinIndex(chatKey, stable.size)
        return List(stable.size) { offset -> stable[(start + offset) % stable.size] }
    }

    fun isAvailable(botId: String, nowMs: Long): Boolean {
        val h = healthByBotId[botId] ?: return true
        return h.isAvailable(nowMs)
    }

    fun healthOf(botId: String): BotHealth? = healthByBotId[botId]

    /**
     * Marks a successful send. Returns true when this bot was previously unhealthy so the caller
     * can send an immediate recovery status message.
     */
    fun recordSuccess(botId: String, nowMs: Long): Boolean {
        val prev = healthByBotId.remove(botId) ?: return false
        return prev.permanentlyDisabled || prev.openUntilMs > 0L || prev.consecutiveFailures > 0
    }

    fun recordRateLimit(botId: String, retryAfterMs: Long, nowMs: Long) {
        val clamped = retryAfterMs.coerceIn(MIN_RATE_LIMIT_MS, MAX_RATE_LIMIT_MS)
        healthByBotId.compute(botId) { _, existing ->
            val base = existing ?: BotHealth(botId)
            base.copy(
                consecutiveFailures = base.consecutiveFailures + 1,
                openUntilMs = maxOf(base.openUntilMs, nowMs + clamped),
                lastReason = "rate_limited",
                lastFailureAtMs = nowMs
            )
        }
    }

    fun recordPermanentFailure(botId: String, reason: String, nowMs: Long) {
        healthByBotId.compute(botId) { _, existing ->
            val base = existing ?: BotHealth(botId)
            base.copy(
                consecutiveFailures = base.consecutiveFailures + 1,
                permanentlyDisabled = true,
                lastReason = reason,
                lastFailureAtMs = nowMs
            )
        }
    }

    /**
     * Records a transient failure inside a 10-minute rolling window. When 3 transient failures
     * happen within 10 minutes, the bot's circuit opens for 30 minutes automatically.
     *
     * @return true when this call just opened the circuit.
     */
    fun recordTransientFailure(botId: String, reason: String, nowMs: Long): Boolean {
        var openedNow = false
        healthByBotId.compute(botId) { _, existing ->
            val base = existing ?: BotHealth(botId)
            val recent = (base.failureTimestampsMs + nowMs)
                .filter { nowMs - it <= FAILURE_WINDOW_MS }
            val shouldOpen = recent.size >= CIRCUIT_FAILURE_THRESHOLD
            if (shouldOpen && nowMs >= base.openUntilMs) {
                openedNow = true
            }
            base.copy(
                consecutiveFailures = base.consecutiveFailures + 1,
                failureTimestampsMs = recent,
                openUntilMs = if (shouldOpen) maxOf(base.openUntilMs, nowMs + CIRCUIT_OPEN_MS) else base.openUntilMs,
                lastReason = reason,
                lastFailureAtMs = nowMs
            )
        }
        return openedNow
    }

    /** Returns true if an immediate alert for this bot+reason has not already fired recently. */
    fun shouldSendImmediateAlert(
        botId: String,
        reasonKey: String,
        nowMs: Long,
        throttleMs: Long = IMMEDIATE_ALERT_THROTTLE_MS
    ): Boolean {
        val key = "$botId|$reasonKey"
        var allowed = false
        lastAlertKeyAtMs.compute(key) { _, prev ->
            if (prev != null && prev > 0L && nowMs - prev < throttleMs) {
                prev
            } else {
                allowed = true
                nowMs
            }
        }
        if (lastAlertKeyAtMs.size > MAX_ALERT_KEYS) {
            val cutoff = maxOf(throttleMs, IMMEDIATE_ALERT_THROTTLE_MS)
            lastAlertKeyAtMs.entries.removeIf { nowMs - it.value >= cutoff }
            if (lastAlertKeyAtMs.size > MAX_ALERT_KEYS) {
                lastAlertKeyAtMs.entries
                    .sortedBy { it.value }
                    .take(lastAlertKeyAtMs.size - MAX_ALERT_KEYS)
                    .forEach { lastAlertKeyAtMs.remove(it.key, it.value) }
            }
        }
        return allowed
    }

    fun resetBot(botId: String) {
        healthByBotId.remove(botId)
    }

    fun resetAll() {
        healthByBotId.clear()
        lastAlertKeyAtMs.clear()
    }

    companion object {
        const val FAILURE_WINDOW_MS = 10L * 60L * 1000L
        const val CIRCUIT_FAILURE_THRESHOLD = 3
        const val CIRCUIT_OPEN_MS = 30L * 60L * 1000L
        const val MIN_RATE_LIMIT_MS = 5_000L
        const val MAX_RATE_LIMIT_MS = 60L * 60L * 1000L
        const val IMMEDIATE_ALERT_THROTTLE_MS = 60_000L
        const val MAX_ALERT_KEYS = 256
        private const val CURSOR_PREFS_NAME = "hisn_bot_pool_rr"

        /** Process-wide shared pool so retries, restarts, and manual saves share the same health state. */
        val shared: BotPoolCoordinator = BotPoolCoordinator()

        // Compiled through IcuRegex: the phone's engine rejects a bare brace and the JDK accepts
        // it, so the guard lives in the compile instead of in a comment asking the next person to
        // remember. A safe pattern passes through unchanged.
        internal val RAW_INPUT_DUMP_REGEX = IcuRegex.compile("Input\\([^)]*\\)")
        internal val TEMPLATE_PLACEHOLDER_REGEX = IcuRegex.compile("\\{\\{[^\\}]*\\}\\}")
        internal val STRAY_BRACES_REGEX = IcuRegex.compile("\\{\\{|\\}\\}")

        /**
         * Strips raw object dumps (`Input(...)`), unresolved `{{...}}` placeholders, and stack
         * frames before showing any text on Telegram or in a phone notification.
         */
        fun sanitizeForUser(raw: String): String {
            if (raw.isBlank()) return "تعذر تنفيذ العملية"
            var cleaned = raw
                .replace(RAW_INPUT_DUMP_REGEX, "")
                .replace(TEMPLATE_PLACEHOLDER_REGEX, "")
                .replace(STRAY_BRACES_REGEX, "")
                .lineSequence()
                .map { it.trim() }
                .filter { line ->
                    line.isNotEmpty() &&
                        !line.startsWith("at ") &&
                        !line.startsWith("Caused by:") &&
                        !line.startsWith("java.") &&
                        !line.startsWith("javax.") &&
                        !line.startsWith("kotlin.") &&
                        !line.startsWith("okhttp3.")
                }
                .joinToString("\n")
                .trim()
            if (cleaned.isBlank()) cleaned = "حدث خطأ تقني غير متوقع، وتم حفظ الرسالة لإعادة المحاولة."
            return cleaned
        }

        fun buildFailureAlertText(
            failedBotLabel: String,
            reasonArabic: String,
            rescuedByBotLabel: String? = null,
            lastMessagePreview: String = "",
            pendingCount: Int = 0
        ): String = buildString {
            append("⚠️ تنبيه عاجل من game\n")
            append("• البوت المتأثر: ${sanitizeForUser(failedBotLabel)}\n")
            append("• السبب: ${sanitizeForUser(reasonArabic)}")
            if (!rescuedByBotLabel.isNullOrBlank()) {
                append("\n• الإجراء: تم التحويل التلقائي فوراً عبر البوت (${sanitizeForUser(rescuedByBotLabel)}) — لم تضع أي رسالة.")
            } else {
                append("\n• الإجراء: الرسالة محفوظة في الطابور وستُرسل تلقائياً فور عودة البوت أو الشبكة.")
            }
            if (pendingCount > 0) {
                append("\n• رسائل بالانتظار: $pendingCount")
            }
            val preview = sanitizeForUser(lastMessagePreview)
            if (lastMessagePreview.isNotBlank() && preview.isNotBlank()) {
                append("\n• آخر رسالة:\n")
                append(if (preview.length > 220) preview.take(220) + "…" else preview)
            }
        }

        fun buildRecoveryAlertText(botLabel: String): String =
            "✅ عاد البوت (${sanitizeForUser(botLabel)}) للعمل طبيعياً وجاهز لإرسال الرسائل."
    }
}
