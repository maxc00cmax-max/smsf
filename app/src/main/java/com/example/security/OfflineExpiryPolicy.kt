package com.example.security

/**
 * What an expired offline token means.
 *
 * The token carries an expiry, and until now the app stored it and never looked at it again, which
 * made a thirty-day token a forever token. The rule is the same one the shop already lives with for
 * the licensed edition: a week of grace with a daily warning, then forwarding stops while the queue,
 * the log and the ledger stay exactly where they are. Nothing is deleted, and nothing pretends the
 * token is still good.
 */
object OfflineExpiryPolicy {

    /** A week after the expiry date before forwarding stops. */
    const val GRACE_MS: Long = 7L * 24L * 60L * 60L * 1000L

    /** One warning a day while the grace window runs. */
    const val WARN_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L

    enum class State { ACTIVE, GRACE, EXPIRED }

    /**
     * @param expiresAtMs 0 means the token was issued without an expiry, which only the admin kind
     * may do; the user edition always carries one.
     */
    fun state(expiresAtMs: Long, nowMs: Long): State = when {
        expiresAtMs <= 0L -> State.ACTIVE
        nowMs < expiresAtMs -> State.ACTIVE
        nowMs < expiresAtMs + GRACE_MS -> State.GRACE
        else -> State.EXPIRED
    }

    fun warningDue(lastWarnedAtMs: Long, nowMs: Long): Boolean =
        lastWarnedAtMs <= 0L || nowMs - lastWarnedAtMs >= WARN_INTERVAL_MS

    fun daysLeftInGrace(expiresAtMs: Long, nowMs: Long): Long {
        val left = (expiresAtMs + GRACE_MS) - nowMs
        if (left <= 0L) return 0L
        return (left + WARN_INTERVAL_MS - 1) / WARN_INTERVAL_MS
    }

    const val WARNING = "صلاحية التوكين خلصت. التحويل شغال لحد أسبوع من تاريخ الانتهاء، وبعدها هيقف."
    const val STOPPED = "التحويل وقف لأن صلاحية التوكين خلصت. الرسائل والسجل والفلوس زي ما هي."
}
