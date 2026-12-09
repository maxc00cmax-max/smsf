package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SmsDispatchDao {
    @Query("SELECT * FROM sms_dispatches ORDER BY createdAtMs DESC LIMIT 100")
    fun observeRecentDispatches(): Flow<List<SmsDispatchEntity>>

    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('SENT', 'DELIVERED')")
    fun observeSuccessCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE status IN ('PENDING', 'SENDING', 'RETRY_SCHEDULED')")
    fun observePendingCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM sms_dispatches 
        WHERE status = 'PENDING' 
           OR (status = 'RETRY_SCHEDULED' AND nextRetryAtMs <= :nowMs)
        ORDER BY createdAtMs ASC
        LIMIT 20
        """
    )
    suspend fun getActionableBatch(nowMs: Long): List<SmsDispatchEntity>

    @Query("SELECT * FROM sms_dispatches WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SmsDispatchEntity?

    @Query("SELECT COUNT(*) FROM sms_dispatches WHERE dedupeHash = :hash AND createdAtMs >= :sinceMs")
    suspend fun countRecentWithHash(hash: String, sinceMs: Long): Int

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

    @Query("UPDATE sms_dispatches SET status = 'PENDING', nextRetryAtMs = 0, errorReason = NULL, updatedAtMs = :nowMs WHERE id = :id")
    suspend fun resetForManualRetry(id: Long, nowMs: Long)

    @Query("DELETE FROM sms_dispatches")
    suspend fun clearAll()
}
