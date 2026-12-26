package com.example.data.channel

/**
 * Several bots behind one destination, sharing the traffic.
 *
 * Telegram caps a bot at roughly 30 messages a second overall and about one a second in a single chat,
 * and stricter in groups. So one bot per shop is a ceiling, and the way past it is a pool: each message
 * goes to exactly one bot - never to all of them - and the pool rotates so the load is shared. A bot
 * that is rate limited steps aside for a cool-off, a bot that fails permanently is marked and skipped,
 * and if the whole pool is out the message is held with one reason until a bot comes back.
 */
object BotPoolPolicy {

    data class Bot(val id: String, val token: String, val chatId: String, val label: String = "")

    data class State(
        val lastSentAtMs: Long = 0L,
        val cooldownUntilMs: Long = 0L,
        val unhealthyReason: String? = null,
        val sentCount: Int = 0
    )

    /** Telegram's own pace, with margin: about 25 a second per bot, about one a second per chat. */
    const val PER_BOT_INTERVAL_MS = 40L
    const val PER_CHAT_INTERVAL_MS = 1_000L

    /** How long a rate-limited bot steps aside before it is tried again. */
    const val RATE_LIMIT_COOLDOWN_MS = 60_000L

    fun isAvailable(state: State?, nowMs: Long): Boolean =
        state == null || (state.unhealthyReason == null && state.cooldownUntilMs <= nowMs)

    fun available(pool: List<Bot>, states: Map<String, State>, nowMs: Long): List<Bot> =
        pool.filter { isAvailable(states[it.id], nowMs) }

    /**
     * The bot this message goes to: the one that has been idle longest, among those that are healthy
     * and past their own pace. Oldest-first is what makes the rotation even without a counter.
     */
    fun choose(pool: List<Bot>, states: Map<String, State>, nowMs: Long): Bot? {
        val ready = available(pool, states, nowMs).filter { bot ->
            val state = states[bot.id]
            state == null || nowMs - state.lastSentAtMs >= PER_BOT_INTERVAL_MS
        }
        return ready.minByOrNull { states[it.id]?.lastSentAtMs ?: 0L }
    }

    fun onSuccess(state: State?, nowMs: Long): State =
        (state ?: State()).copy(
            lastSentAtMs = nowMs,
            cooldownUntilMs = 0L,
            sentCount = (state?.sentCount ?: 0) + 1
        )

    fun onRateLimited(state: State?, nowMs: Long, retryAfterMs: Long = RATE_LIMIT_COOLDOWN_MS): State =
        (state ?: State()).copy(cooldownUntilMs = nowMs + retryAfterMs.coerceAtLeast(PER_CHAT_INTERVAL_MS))

    fun onTemporaryFailure(state: State?, nowMs: Long): State =
        (state ?: State()).copy(cooldownUntilMs = nowMs + RATE_LIMIT_COOLDOWN_MS)

    /** Permanent means the bot itself is wrong: a dead token, a chat it cannot post to. */
    fun onPermanentFailure(state: State?, reason: String): State =
        (state ?: State()).copy(unhealthyReason = reason.ifBlank { "فشل دائم" })

    fun onRecovered(state: State?): State = (state ?: State()).copy(unhealthyReason = null, cooldownUntilMs = 0L)

    /** Arabic for the pool as a whole, so a held message says why it is waiting. */
    fun holdReason(pool: List<Bot>, states: Map<String, State>, nowMs: Long): String = when {
        pool.isEmpty() -> "مفيش بوتات في المجموعة"
        available(pool, states, nowMs).isEmpty() ->
            "كل بوتات المجموعة مش متاحة دلوقتي — الرسالة محفوظة وهتتبعت أول ما واحد يرجع"
        else -> "البوتات مشغولة بحدود تليجرام — الرسالة محفوظة وهتتبعت بالترتيب"
    }
}
