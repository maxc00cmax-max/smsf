package com.example.sms

/**
 * How long one drain pass may keep working through a backlog.
 *
 * A pass used to take one batch and stop. A burst of a hundred messages then left eighty for the
 * next alarm, which is up to fifteen minutes away: that is the "it arrives in a clump later" she
 * described. The pass now continues while it is still sending and still inside its budget, so a
 * burst goes out back to back, and the budget keeps one pass from holding the queue lock for ever.
 */
object DrainPass {

    /** A single pass works for at most this long before it yields to the next trigger. */
    const val BUDGET_MS = 45_000L

    /**
     * Whether the pass should take another batch.
     *
     * @param processed how many rows this pass has sent so far. Zero means there is nothing left to
     *   send (every remaining row is waiting on a retry), so another batch would only spin.
     */
    fun shouldContinue(
        processed: Int,
        elapsedMs: Long,
        budgetMs: Long = BUDGET_MS
    ): Boolean = processed > 0 && elapsedMs in 0 until budgetMs
}
