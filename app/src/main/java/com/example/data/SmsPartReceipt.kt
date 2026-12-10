package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Entity(
    tableName = "sms_part_receipts",
    primaryKeys = ["dispatchId", "attempt", "kind", "partIndex"],
    foreignKeys = [ForeignKey(
        entity = SmsDispatchEntity::class,
        parentColumns = ["id"],
        childColumns = ["dispatchId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class SmsPartReceipt(val dispatchId: Long, val attempt: Int, val kind: String, val partIndex: Int)

@Dao
interface SmsPartReceiptDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun record(receipt: SmsPartReceipt): Long

    @Query("SELECT COUNT(*) FROM sms_part_receipts WHERE dispatchId = :id AND attempt = :attempt AND kind = :kind")
    suspend fun count(id: Long, attempt: Int, kind: String): Int
}
