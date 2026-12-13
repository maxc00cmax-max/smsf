package com.example.sms

import kotlinx.coroutines.CancellationException

/**
 * The rule for every framework callback this app registers: it never throws out.
 *
 * A notification listener, a broadcast receiver, a service and a job are all called by the system
 * inside this app's process. Anything thrown out of one of them goes into the system's dispatch and
 * takes the whole process with it, which in this app also stops SMS forwarding: one unreadable
 * notification or one broken vault read becomes a dead shop phone with nothing on screen to explain
 * it. So the body of each callback is guarded, and the only thing that passes through is
 * cancellation, which is the runtime telling the work to stop rather than an error.
 */
object FrameworkCallbackGuard {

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
