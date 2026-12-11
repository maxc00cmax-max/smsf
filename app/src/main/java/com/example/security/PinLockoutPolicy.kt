package com.example.security

/**
 * What happens when the six-digit PIN is entered wrong.
 *
 * Two failures are worse than a wrong PIN: a lock that a force-quit resets, and a lock that leaves a
 * paying shop with no way back in. So the state is written down (the caller persists it, so a restart
 * continues the count instead of clearing it), the cooldown grows to a ceiling rather than to a wipe,
 * and after ten wrong tries the admin token is the way out. Nothing here ever erases data, and the
 * gate lives in front of the screen, never in front of capture: forwarding keeps running while the
 * app is locked.
 */
object PinLockoutPolicy {

    /** Wrong tries before the first cooldown. */
    const val ATTEMPTS_BEFORE_COOLDOWN = 5

    /** Wrong tries after which only the admin token unlocks, not patience. */
    const val ATTEMPTS_BEFORE_ADMIN = 10

    const val FIRST_COOLDOWN_MS = 30_000L
    const val MAX_COOLDOWN_MS = 5L * 60_000L

    data class State(val wrongAttempts: Int = 0, val lockedUntilMs: Long = 0L) {

        fun isLocked(nowMs: Long): Boolean = lockedUntilMs > nowMs

        fun remainingLockMs(nowMs: Long): Long = (lockedUntilMs - nowMs).coerceAtLeast(0L)

        fun needsAdminToken(): Boolean = wrongAttempts >= ATTEMPTS_BEFORE_ADMIN
    }

    fun onWrongPin(state: State, nowMs: Long): State {
        val attempts = state.wrongAttempts + 1
        if (attempts < ATTEMPTS_BEFORE_COOLDOWN) return State(attempts, 0L)
        return State(attempts, nowMs + cooldownFor(attempts))
    }

    /**
     * The cooldown doubles with every try past the fifth, up to the ceiling. It is a wait, not a
     * punishment: the shop can always sit it out, unless the admin-token threshold is reached.
     */
    fun cooldownFor(wrongAttempts: Int): Long {
        if (wrongAttempts < ATTEMPTS_BEFORE_COOLDOWN) return 0L
        val steps = wrongAttempts - ATTEMPTS_BEFORE_COOLDOWN
        var cooldown = FIRST_COOLDOWN_MS
        repeat(steps.coerceAtMost(10)) { cooldown = (cooldown * 2).coerceAtMost(MAX_COOLDOWN_MS) }
        return cooldown.coerceAtMost(MAX_COOLDOWN_MS)
    }

    fun onCorrectPin(): State = State()

    /** The admin token was accepted on the lock screen: the count starts again from zero. */
    fun onAdminRecovery(): State = State()
}
