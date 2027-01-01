package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

// One table, one contract: the queue, its retries, its dedupe window and its retention all read
// and write the same rows, so they stay together rather than being split across DAOs that would
// each need the same indexes.
@Suppress("TooManyFunctions", "ComplexInterface")
@Dao
interface SmsDispatchDao {
    @Query(
        "SELECT * FROM sms_dispatches WHERE " + TestRows.REAL_ROWS +
            " ORDER BY createdAtMs DESC LIMIT 100"
    )
    fun observeRecentDispatches(): Flow<List<SmsDispatchEntity>>

    @Query(
        "SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'DEFERRED') AND " +
            TestRows.REAL_ROWS
    )
    suspend fun countQueued(): Int

    /** The row that has been waiting longest, so a stuck queue can say why and for how long. */
    @Query(
        "SELECT * FROM sms_dispatches WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'DEFERRED') AND " +
            TestRows.REAL_ROWS + " ORDER BY createdAtMs ASC, id ASC LIMIT :limit"
    )
    suspend fun oldestQueued(limit: Int): List<SmsDispatchEntity>

    @Query(
        "SELECT id FROM sms_dispatches WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'DEFERRED') " +
            "ORDER BY createdAtMs ASC, id ASC LIMIT :limit"
    )
    suspend fun oldestQueuedIds(limit: Int): List<Long>

    @Query(
        "UPDATE sms_dispatches SET status = 'DROPPED', errorReason = :reason, updatedAtMs = :nowMs " +
            "WHERE id IN (:ids)"
    )
    suspend fun dropQueued(ids: List<Long>, reason: String, nowMs: Long): Int

    @Query(
        "SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('SENT', 'DELIVERED') AND " + TestRows.REAL_ROWS
    )
    fun observeSuccessCount(): Flow<Int>

    /** How many messages have actually gone out, read once, for the settings latch. */
    @Query(
        "SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('SENT', 'DELIVERED') AND " + TestRows.REAL_ROWS
    )
    suspend fun countDeliveredNow(): Int

    @Query(
        "SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('PENDING', 'SENDING', 'RETRY_SCHEDULED', 'DEFERRED') AND " +
            TestRows.REAL_ROWS
    )
    fun observePendingCount(): Flow<Int>

    @Query(
        """
        SELECT q.* FROM sms_dispatches q
        WHERE (q.status = 'PENDING'
           OR (q.status IN ('RETRY_SCHEDULED', 'DEFERRED') AND q.nextRetryAtMs <= :nowMs))
          AND NOT EXISTS (
            SELECT 1 FROM sms_dispatches older
            WHERE older.destinationId = q.destinationId AND older.channel = q.channel
              AND (older.createdAtMs < q.createdAtMs OR (older.createdAtMs = q.createdAtMs AND older.id < q.id))
              AND older.status IN ('PENDING', 'SENDING', 'RETRY_SCHEDULED', 'DEFERRED')
          )
        ORDER BY q.createdAtMs ASC, q.id ASC
        LIMIT 20
        """
    )
    suspend fun getActionableBatch(nowMs: Long): List<SmsDispatchEntity>

    @Query("SELECT * FROM sms_dispatches WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SmsDispatchEntity?

    /** Rows held by a reason, so the event that clears that reason can release them. */
    @Query(
        "SELECT * FROM sms_dispatches WHERE status = 'FAILED' AND " + TestRows.REAL_ROWS +
            " ORDER BY createdAtMs ASC LIMIT 200"
    )
    suspend fun heldRows(): List<SmsDispatchEntity>

    /**
     * Dedupe is per destination, not per channel: the same message has to reach every destination
     * once, and a retry has to skip the destinations that already have it.
     */
    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE dedupeHash = :hash AND destinationId = :destinationId AND createdAtMs >= :sinceMs")
    suspend fun countRecentWithHash(hash: String, destinationId: String, sinceMs: Long): Int

    /**
     * The send-time guard: has this exact text already reached this destination recently?
     *
     * It is keyed on the body rather than on the capture route's identity, because one incoming SMS
     * can reach the queue through the receiver and through a notification, and those two rows never
     * share a hash. What they do share is the text that would arrive twice.
     *
     * The sender is part of the key: the same words from two different senders are two events, and
     * suppressing the second one would swallow a real message.
     */
    @Query(
        """
        SELECT COUNT(*) FROM sms_dispatches
        WHERE destinationId = :destinationId AND messageBody = :body
          AND originalSender = :sender AND id != :id
          AND status IN ('SENT', 'DELIVERED') AND createdAtMs >= :sinceMs
        """
    )
    suspend fun countDeliveredSameBody(
        destinationId: String,
        body: String,
        sender: String,
        id: Long,
        sinceMs: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SmsDispatchEntity): Long

    @Query("UPDATE sms_dispatches SET status = :status, errorReason = :errorReason, updatedAtMs = :nowMs WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, errorReason: String?, nowMs: Long)

    /**
     * Takes one row for one sender, atomically.
     *
     * The inline send on capture and the background drain can both reach the same row. Reading the
     * status and then writing it is a race that sends the same message twice; this single UPDATE is
     * the claim, and only the caller that gets 1 back may send.
     */
    @Query(
        """
        UPDATE sms_dispatches SET status = 'SENDING', updatedAtMs = :nowMs
        WHERE id = :id AND status IN ('PENDING', 'RETRY_SCHEDULED', 'DEFERRED')
        """
    )
    suspend fun claimForSend(id: Long, nowMs: Long): Int

    @Query(
        """
        UPDATE sms_dispatches 
        SET status = :status, retryCount = :retryCount, nextRetryAtMs = :nextRetryAtMs, errorReason = :errorReason, updatedAtMs = :nowMs 
        WHERE id = :id
        """
    )
    suspend fun scheduleRetry(
        id: Long,
        status: String,
        retryCount: Int,
        nextRetryAtMs: Long,
        errorReason: String?,
        nowMs: Long
    )

    /** Used for environment failures: retry later without spending the bounded ladder. */
    @Query(
        """
        UPDATE sms_dispatches 
        SET status = :status, nextRetryAtMs = :nextRetryAtMs, errorReason = :errorReason, updatedAtMs = :nowMs 
        WHERE id = :id
        """
    )
    suspend fun deferUntil(
        id: Long,
        status: String,
        nextRetryAtMs: Long,
        errorReason: String?,
        nowMs: Long
    )

    /** Releases environment-deferred rows immediately once internet connectivity returns. */
    @Query(
        """
        UPDATE sms_dispatches
        SET nextRetryAtMs = 0, updatedAtMs = :nowMs
        WHERE status = 'DEFERRED' AND nextRetryAtMs > :nowMs
        """
    )
    suspend fun wakeDeferredForNetwork(nowMs: Long): Int

    /**
     * Puts a failed row back in the queue for a manual retry.
     *
     * The reason is kept, not cleared. Clearing it is why a failed message she had just repaired
     * showed no cause at all: the one line that explained the failure was deleted by the action she
     * took to fix it.
     */
    @Query(
        """
        UPDATE sms_dispatches SET status = 'PENDING', nextRetryAtMs = 0, updatedAtMs = :nowMs
        WHERE id = :id AND status IN ('FAILED', 'RETRY_SCHEDULED', 'SENT_UNCONFIRMED', 'DEFERRED', 'DROPPED')
        """
    )
    suspend fun resetForManualRetry(id: Long, nowMs: Long)

    /**
     * Re-binds a notification captured while no destination matched or existed to the newly ready
     * destination and queues it for sending without losing its text or arrival order.
     */
    @Query(
        """
        UPDATE sms_dispatches
        SET destinationId = :destinationId,
            destinationLabel = :destinationLabel,
            channel = :channel,
            targetPhone = :targetPhone,
            sendSubscriptionId = :sendSubscriptionId,
            status = 'PENDING',
            nextRetryAtMs = 0,
            updatedAtMs = :nowMs
        WHERE id = :id AND status = 'FAILED' AND channel = ''
        """
    )
    suspend fun bindHeldRowForRetry(
        id: Long,
        destinationId: String,
        destinationLabel: String,
        channel: String,
        targetPhone: String,
        sendSubscriptionId: Int,
        nowMs: Long
    ): Int

    /**
     * Rows the carrier took but whose sent callback never arrived. They are marked terminal,
     * never resent, so a lost callback cannot turn into a duplicate message for the customer.
     */
    @Query("SELECT * FROM sms_dispatches WHERE status = 'SENDING' AND updatedAtMs <= :staleBeforeMs")
    suspend fun getStaleSending(staleBeforeMs: Long): List<SmsDispatchEntity>

    @Query(
        """
        UPDATE sms_dispatches SET status = 'SENT_UNCONFIRMED', errorReason = :reason, updatedAtMs = :nowMs
        WHERE id = :id AND status = 'SENDING' AND updatedAtMs <= :staleBeforeMs
        """
    )
    suspend fun markSendingUnconfirmed(id: Long, staleBeforeMs: Long, reason: String, nowMs: Long): Int

    /**
     * Drops the message body of old rows that actually reached the destination, and keeps everything
     * the delivery log needs.
     *
     * Retention is by delivery state first and age second, on purpose. A body that has not been
     * delivered is the message itself: clearing it under a retention window would throw away a
     * payment notification the shop never received, and the totals computed from these rows would be
     * wrong with nothing on screen to say so. So a row that is still owed keeps its text however long
     * it is owed, and only a delivered row ages out.
     */
    @Query(
        """
        UPDATE sms_dispatches 
        SET messageBody = :placeholder, updatedAtMs = :nowMs 
        WHERE createdAtMs < :cutoffMs AND messageBody != :placeholder
          AND status IN ('SENT', 'DELIVERED')
        """
    )
    suspend fun pruneBodiesBefore(cutoffMs: Long, placeholder: String, nowMs: Long): Int

    /**
     * Drops delivered rows once they are past the retention window. Without this the table grows for
     * ever on a shop phone that forwards all day, and the dedupe history it carries grows with it.
     *
     * Undelivered rows are never deleted, whatever their age: pending, sending, waiting on a retry,
     * and failed are all still owed to the shop. A failed row is the one that most needs keeping,
     * because it is the message whose money never arrived.
     */
    @Query(
        """
        DELETE FROM sms_dispatches
        WHERE status IN ('SENT', 'DELIVERED', 'SUPPRESSED')
          AND createdAtMs < :cutoffMs
        """
    )
    suspend fun deleteTerminalBefore(cutoffMs: Long): Int

    /** Rows the ceiling took out of the queue. They are owed to the shop and must be visible. */
    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE status = 'DROPPED'")
    suspend fun countDropped(): Int

    /** Puts every dropped row back in the queue, so nothing is silently lost. */
    @Query(
        """
        UPDATE sms_dispatches
        SET status = 'PENDING', errorReason = NULL, nextRetryAtMs = 0, updatedAtMs = :nowMs
        WHERE status = 'DROPPED'
        """
    )
    suspend fun requeueDropped(nowMs: Long): Int

    @Query(
        """
        UPDATE sms_dispatches SET status = 'FAILED', errorReason = :reason, updatedAtMs = :now
        WHERE destinationId = :destinationId AND status IN ('PENDING', 'RETRY_SCHEDULED', 'DEFERRED')
        """
    )
    suspend fun failUnsentForDestination(destinationId: String, reason: String, now: Long): Int

    /** Hands pending pool messages to another enabled bot in the same chat pool when one bot is turned off. */
    @Query(
        """
        UPDATE sms_dispatches
        SET destinationId = :newDestinationId, destinationLabel = :newDestinationLabel, updatedAtMs = :now
        WHERE destinationId = :oldDestinationId AND status IN ('PENDING', 'RETRY_SCHEDULED', 'DEFERRED')
        """
    )
    suspend fun reassignUnsentDestination(
        oldDestinationId: String,
        newDestinationId: String,
        newDestinationLabel: String,
        now: Long
    ): Int

    @Query("DELETE FROM sms_dispatches WHERE status IN ('SENT', 'DELIVERED', 'SENT_UNCONFIRMED', 'SUPPRESSED', 'FAILED')")
    suspend fun clearAll()
}
