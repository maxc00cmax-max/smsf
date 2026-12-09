package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.channel.DispatchChannelNames

object DispatchStatus {
    const val PENDING = "PENDING"
    const val SENDING = "SENDING"
    const val SENT = "SENT"
    const val DELIVERED = "DELIVERED"
    const val RETRY_SCHEDULED = "RETRY_SCHEDULED"

    /** Environment problem (no internet, Telegram down). Long horizon, no ladder burn. */
    const val DEFERRED = "DEFERRED"
    const val FAILED = "FAILED"
}

@Entity(
    tableName = "sms_dispatches",
    indices = [
        Index(value = ["status", "nextRetryAtMs"]),
        Index(value = ["dedupeHash", "createdAtMs"]),
        Index(value = ["createdAtMs"])
    ]
)
data class SmsDispatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val originalSender: String,
    val matchedSection: String,
    val messageBody: String,
    val targetPhone: String,
    val subscriptionId: Int,
    val dedupeHash: String,
    val channel: String = DispatchChannelNames.SMS,
    val status: String = DispatchStatus.PENDING,
    val retryCount: Int = 0,
    val nextRetryAtMs: Long = 0L,
    val errorReason: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)
