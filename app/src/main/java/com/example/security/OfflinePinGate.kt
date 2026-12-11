package com.example.security

/**
 * The PIN in front of the offline edition's screen.
 *
 * It wraps the rules rather than restating them: the six-digit shape and the hash live in
 * [OfflineEditionStore], the counting and cooldowns in [PinLockoutPolicy], and this decides what the
 * screen should say. Nothing here can wipe anything, and nothing here sits in front of capture: the
 * forwarding service keeps running while the screen is locked.
 */
class OfflinePinGate(
    private val edition: OfflineEditionStore,
    private val readLockout: () -> PinLockoutPolicy.State,
    private val saveLockout: (PinLockoutPolicy.State) -> Unit,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    sealed interface Result {
        data object Accepted : Result

        /** Wrong PIN. [attemptsBeforeAdmin] counts down; [lockedForSeconds] is 0 until a cooldown starts. */
        data class Wrong(val attemptsBeforeAdmin: Int, val lockedForSeconds: Long) : Result

        data class Locked(val secondsRemaining: Long) : Result

        /** Only the admin token gets past this. */
        data object NeedsAdminToken : Result

        /** The PIN could not be set: not six digits, or the two entries did not match. */
        data class PinRejected(val reason: String) : Result
    }

    fun setPin(pin: String, confirmation: String): Result {
        if (pin != confirmation) return Result.PinRejected(MISMATCH)
        if (!edition.setPin(pin)) return Result.PinRejected(NOT_SIX_DIGITS)
        saveLockout(PinLockoutPolicy.onCorrectPin())
        return Result.Accepted
    }

    fun submit(pin: String): Result {
        val now = nowMs()
        val state = readLockout()
        // The admin threshold is checked first on purpose: once the tries are gone, waiting out the
        // cooldown must not look like a way back in. The admin token is the only door from here.
        if (state.needsAdminToken()) return Result.NeedsAdminToken
        if (state.isLocked(now)) return Result.Locked((state.remainingLockMs(now) + 999L) / 1000L)

        if (edition.verifyPin(pin)) {
            saveLockout(PinLockoutPolicy.onCorrectPin())
            return Result.Accepted
        }

        val next = PinLockoutPolicy.onWrongPin(state, now)
        saveLockout(next)
        if (next.needsAdminToken()) return Result.NeedsAdminToken
        return Result.Wrong(
            attemptsBeforeAdmin = PinLockoutPolicy.ATTEMPTS_BEFORE_ADMIN - next.wrongAttempts,
            lockedForSeconds = (next.remainingLockMs(now) + 999L) / 1000L
        )
    }

    companion object {
        const val MISMATCH = "الرقمين مش زي بعض. جرّب تاني."
        const val NOT_SIX_DIGITS = "الرقم لازم ٦ أرقام."
    }
}
