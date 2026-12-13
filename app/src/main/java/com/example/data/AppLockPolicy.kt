package com.example.data

/**
 * What the lock button does.
 *
 * On a phone with a PIN it locks: the next thing shown is the PIN screen, the licence stays, and
 * nothing is sent to the server. That is what a shop owner means by the lock icon, and it is the
 * whole point of the PIN she asked for.
 *
 * A phone with no PIN has nothing to lock with, so the button keeps its older meaning and ends the
 * session, which does need a new token from the admin. Keeping the two apart is what stops a lock
 * tap from costing her a token.
 */
object AppLockPolicy {

    enum class Action {
        /** Show the PIN screen; the licence is untouched. */
        LOCK_TO_PIN,

        /** End the session: the licence is revoked locally and a new token is needed. */
        END_SESSION
    }

    fun action(hasPin: Boolean): Action = if (hasPin) Action.LOCK_TO_PIN else Action.END_SESSION
}
