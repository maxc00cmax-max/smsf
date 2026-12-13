package com.example.sms

import kotlinx.coroutines.CancellationException

/**
 * The rule for a notification listener callback: it never throws out.
 *
 * A listener runs inside this app's process and is called for every notification on the phone, all
 * day. Anything thrown out of `onNotificationPosted` goes into the framework's dispatch, and the
 * whole app dies with it, which also stops SMS forwarding: one unreadable notification becomes a dead
 * shop phone. So the callback body is guarded, and the only thing that passes through is
 * cancellation, which is the runtime telling this coroutine to stop rather than an error.
 */
object NotificationListenerGuard {

    /** Runs [block] and swallows anything it throws, except cancellation. */
    inline fun guard(block: () -> Unit) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Deliberately silent: the alternative is a crashed app and a shop that stops forwarding.
        }
    }
}
