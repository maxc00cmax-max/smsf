package com.example.data

/**
 * The queue under a burst: it grows, it drains in order, and volume never loses a message.
 *
 * This is a money app. What it captures are balance and transfer notifications, so a message that is
 * discarded under load is a payment the shop never sees, and the totals it reports are wrong with
 * nothing on screen to say so. A queue that drops the oldest when a burst arrives is not back-pressure,
 * it is loss.
 *
 * So volume is answered by storage, not by discarding: the queue grows durably in SQLite (which
 * survives a process kill) and the drain is paced, one batch per tick and one message per destination
 * in flight, so a backlog comes back as an ordered trickle rather than a burst of sends. The pending
 * count on the dashboard is the visible "still owed" figure.
 *
 * [BACKLOG_CEILING] is a last resort for the case where a phone's storage is genuinely at risk after
 * days of a dead destination. It is not a working cap, and reaching it is a state the app has to say
 * out loud rather than absorb silently.
 */
object QueueCapPolicy {

    /** A safety ceiling far above any real burst. Hitting it is an incident, not routine. */
    const val BACKLOG_CEILING = 50_000

    /** Messages sent per drain tick, so a backlog comes back as a steady trickle. */
    const val DRAIN_BATCH = 20

    const val DROP_REASON = "الطابور وصل حده الأقصى، أقدم رسالة اتشالت"

    fun overflow(queued: Int, cap: Int = BACKLOG_CEILING): Int = (queued - cap).coerceAtLeast(0)

    /**
     * Trims only at the safety ceiling. Under any normal burst this does nothing at all.
     *
     * @return how many were dropped, so the caller can say so instead of the loss being invisible.
     */
    suspend fun trim(dao: SmsDispatchDao, nowMs: Long, cap: Int = BACKLOG_CEILING): Int {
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
