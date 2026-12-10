package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MissedInboundDao {
    @Query("SELECT * FROM missed_inbound ORDER BY createdAtMs DESC LIMIT 20")
    fun observeRecent(): Flow<List<MissedInboundEntity>>

    /** Collapses a chatty sender into one visible row instead of one per message. */
    @Query(
        "SELECT COUNT(*) FROM missed_inbound WHERE sender = :sender AND reason = :reason AND createdAtMs >= :sinceMs"
    )
    suspend fun countRecent(sender: String, reason: String, sinceMs: Long): Int

    @Insert
    suspend fun insert(entity: MissedInboundEntity): Long

    @Query("DELETE FROM missed_inbound WHERE createdAtMs < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM missed_inbound")
    suspend fun clearAll()
}
