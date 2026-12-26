package com.example.sms

/** What one send attempt did, as far as the rest of the batch is concerned. */
internal enum class AttemptOutcome {
    /** The channel took the message (for SMS the carrier callback still decides DELIVERED). */
    SENT,

    /** A real send failure that is booked for another attempt. */
    RETRY_LATER,

    /** The environment is the problem: no network, channel down. Another attempt is booked. */
    DEFERRED,

    /** Terminal: the message itself cannot be delivered, or the ladder ran out. */
    FAILED,

    /** The same event already reached this destination; nothing was sent and nothing is retried. */
    SUPPRESSED,

    /** Another sender already claimed this row (the inline path and the drain both run). */
    CLAIMED_ELSEWHERE
}

/**
 * Ordering rule for one drain pass.
 *
 * Rows are drained oldest first. When one of them is coming back for another attempt, the messages
 * behind it wait their turn, so what the shop's phone receives matches the order the messages
 * arrived in. A terminal failure does not block anything: it is finished, and holding the queue
 * behind it would stop forwarding over one bad row.
 */
internal object DispatchOrdering {
    fun blocksFollowing(outcome: AttemptOutcome): Boolean =
        outcome == AttemptOutcome.RETRY_LATER || outcome == AttemptOutcome.DEFERRED
}
