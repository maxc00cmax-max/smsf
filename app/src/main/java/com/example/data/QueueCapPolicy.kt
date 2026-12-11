package com.example.data

/**
 * A bounded queue, and a drain that is paced rather than a burst.
 *
 * An unbounded queue is a phone that dies slowly: a shop whose destination is down for a day comes
 * back to thousands of rows and a burst of sends the moment it returns. So the queue has a ceiling,
 * the oldest goes first when it is hit, the dropped rows stay visible as their own status, and the
 * count is reported rather than hidden. The drain is a batch per tick, oldest first.
 */
object QueueCapPolicy {

    /** Enough for a day or two of a busy shop, small enough that the phone stays healthy. */
    const val DEFAULT_CAP = 500

    /** Messages sent per drain tick, so a backlog comes back as a steady trickle. */
    const val DRAIN_BATCH = 20

    const val DROP_REASON = "الطابور اتملى، أقدم رسالة اتشالت"

    fun overflow(queued: Int, cap: Int = DEFAULT_CAP): Int = (queued - cap).coerceAtLeast(0)

    /**
     * Drops the oldest queued rows until the queue is inside the cap.
     *
     * @return how many were dropped, so the caller can say so instead of the loss being invisible.
     */
    suspend fun trim(dao: SmsDispatchDao, nowMs: Long, cap: Int = DEFAULT_CAP): Int {
        val excess = overflow(dao.countQueued(), cap)
        if (excess <= 0) return 0
        val ids = dao.oldestQueuedIds(excess)
        if (ids.isEmpty()) return 0
        dao.dropQueued(ids, DROP_REASON, nowMs)
        return ids.size
    }

    /** How many to drain this tick. Never more than [batch], however long the backlog is. */
    fun drainBatch(queued: Int, batch: Int = DRAIN_BATCH): Int = queued.coerceIn(0, batch)
}
