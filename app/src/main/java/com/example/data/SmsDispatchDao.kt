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
    @Query("SELECT * FROM sms_dispatches ORDER BY createdAtMs DESC LIMIT 100")
    fun observeRecentDispatches(): Flow<List<SmsDispatchEntity>>

    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'DEFERRED')")
    suspend fun countQueued(): Int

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

    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('SENT', 'DELIVERED')")
    fun observeSuccessCount(): Flow<Int>

    /** How many messages have actually gone out, read once, for the settings latch. */
    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('SENT', 'DELIVERED')")
    suspend fun countDeliveredNow(): Int

    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('PENDING', 'SENDING', 'RETRY_SCHEDULED', 'DEFERRED')")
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

    /**
     * Dedupe is per destination, not per channel: the same message has to reach every destination
     * once, and a retry has to skip the destinations that already have it.
     */
    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE dedupeHash = :hash AND destinationId = :destinationId AND createdAtMs >= :sinceMs")
    suspend fun countRecentWithHash(hash: String, destinationId: String, sinceMs: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SmsDispatchEntity): Long

    @Query("UPDATE sms_dispatches SET status = :status, errorReason = :errorReason, updatedAtMs = :nowMs WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, errorReason: String?, nowMs: Long)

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

    @Query(
        """
        UPDATE sms_dispatches SET status = 'PENDING', nextRetryAtMs = 0, errorReason = NULL, updatedAtMs = :nowMs
        WHERE id = :id AND status IN ('FAILED', 'RETRY_SCHEDULED')
        """
    )
    suspend fun resetForManualRetry(id: Long, nowMs: Long)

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
          AND status IN ('SENT', 'DELIVERED', 'SENT_UNCONFIRMED')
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
        WHERE status IN ('SENT', 'DELIVERED', 'SENT_UNCONFIRMED')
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

    @Query("DELETE FROM sms_dispatches WHERE status IN ('SENT', 'DELIVERED', 'SENT_UNCONFIRMED', 'FAILED')")
    suspend fun clearAll()
}
