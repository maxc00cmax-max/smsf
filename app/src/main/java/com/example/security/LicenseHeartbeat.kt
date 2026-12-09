package com.example.security

/**
 * What the last server check said about this licence, kept across restarts.
 *
 * The signed offline token is the hard limit on a phone with no backend; this state is what
 * lets the 24/7 service notice a revocation or an expiry that happened after activation.
 */
data class LicenseHeartbeatState(
    val lastAttemptAtMs: Long = 0L,
    val lastSuccessAtMs: Long = 0L,
    val lastStatus: String = STATUS_UNKNOWN,
    val consecutiveFailures: Int = 0
) {
    val hasEverSucceeded: Boolean
        get() = lastSuccessAtMs > 0L

    companion object {
        const val STATUS_UNKNOWN = "unknown"
        const val STATUS_ACTIVE = "active"
        const val STATUS_REVOKED = "revoked"
        const val STATUS_EXPIRED = "expired"
        const val STATUS_LOCKED = "locked"
    }
}

/** What the service should do about forwarding, given the last check. */
enum class HeartbeatDecision {
    /** The server confirmed an active licence, or the check is not due yet. */
    PROCEED,

    /** The server could not be reached, but we are still inside the grace window. */
    PROCEED_OFFLINE,

    /** The server says the licence was revoked. Forwarding stops. */
    BLOCK_REVOKED,

    /** The server says the licence expired, or does not know this token. Forwarding stops. */
    BLOCK_EXPIRED,

    /** Configured backend, previously verified, unreachable for longer than the grace window. */
    BLOCK_UNVERIFIED
}

/**
 * Timing and verdict rules for the licence heartbeat.
 *
 * Every shop checks the same backend, so the interval carries a jitter: without it a fleet
 * that was activated on the same day would hit the server in the same minute, forever.
 */
object LicenseHeartbeatPolicy {

    /** How often a reachable phone re-checks, before jitter. */
    const val INTERVAL_MS: Long = 6L * 60L * 60L * 1000L

    /** How long a previously verified shop may stay unreachable before forwarding stops. */
    const val GRACE_MS: Long = 72L * 60L * 60L * 1000L

    /** Half-width of the jitter window around [INTERVAL_MS]. */
    const val MAX_JITTER_MS: Long = 45L * 60L * 1000L

    /** Interval plus or minus a jitter, from a random fraction in [0, 1). */
    fun nextDelayMs(randomFraction: Double): Long {
        val clamped = randomFraction.coerceIn(0.0, 0.999_999)
        val offset = ((clamped * 2.0) - 1.0) * MAX_JITTER_MS
        return INTERVAL_MS + offset.toLong()
    }

    fun isDue(state: LicenseHeartbeatState, nowMs: Long, intervalMs: Long = INTERVAL_MS): Boolean =
        state.lastAttemptAtMs <= 0L || nowMs - state.lastAttemptAtMs >= intervalMs

    /**
     * The verdict for the current moment. Deliberately narrow: forwarding stops on an explicit
     * revocation, an explicit expiry, or an unreachable backend past the grace window after a
     * check that once succeeded. A phone with no backend configured is left alone, because
     * there is nothing to ask and the signed token's own expiry is the limit there.
     */
    fun decide(
        state: LicenseHeartbeatState,
        nowMs: Long,
        serverConfigured: Boolean
    ): HeartbeatDecision {
        if (!serverConfigured) return HeartbeatDecision.PROCEED

        when (state.lastStatus) {
            LicenseHeartbeatState.STATUS_REVOKED,
            LicenseHeartbeatState.STATUS_LOCKED -> return HeartbeatDecision.BLOCK_REVOKED
            LicenseHeartbeatState.STATUS_EXPIRED -> return HeartbeatDecision.BLOCK_EXPIRED
        }

        if (!state.hasEverSucceeded) return HeartbeatDecision.PROCEED_OFFLINE
        if (nowMs - state.lastSuccessAtMs > GRACE_MS) return HeartbeatDecision.BLOCK_UNVERIFIED
        return if (state.lastStatus == LicenseHeartbeatState.STATUS_ACTIVE) {
            HeartbeatDecision.PROCEED
        } else {
            HeartbeatDecision.PROCEED_OFFLINE
        }
    }

    /** True when this verdict must stop the queue rather than let it drain. */
    fun stopsForwarding(decision: HeartbeatDecision): Boolean = when (decision) {
        HeartbeatDecision.BLOCK_REVOKED,
        HeartbeatDecision.BLOCK_EXPIRED,
        HeartbeatDecision.BLOCK_UNVERIFIED -> true
        HeartbeatDecision.PROCEED,
        HeartbeatDecision.PROCEED_OFFLINE -> false
    }

    /** Operator-facing Arabic text for the dashboard, the log and the service notification. */
    fun reasonArabic(decision: HeartbeatDecision): String = when (decision) {
        HeartbeatDecision.PROCEED -> "الترخيص مؤكد من السيرفر"
        HeartbeatDecision.PROCEED_OFFLINE -> "لا يوجد اتصال بالسيرفر، التوجيه يعمل ضمن فترة السماح"
        HeartbeatDecision.BLOCK_REVOKED -> "موقوف: الترخيص ملغي من السيرفر"
        HeartbeatDecision.BLOCK_EXPIRED -> "موقوف: الترخيص منتهي الصلاحية على السيرفر"
        HeartbeatDecision.BLOCK_UNVERIFIED -> "موقوف مؤقتاً: تعذر التحقق من الترخيص أكثر من 72 ساعة، تحقق من الإنترنت"
    }
}
