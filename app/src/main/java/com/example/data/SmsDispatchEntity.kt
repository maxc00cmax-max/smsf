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

    /**
     * The carrier took the message but its sent callback never arrived. Terminal on purpose:
     * resending a message that may already have reached the customer is worse than leaving it
     * unconfirmed and visible in the log.
     */
    const val SENT_UNCONFIRMED = "SENT_UNCONFIRMED"
    const val FAILED = "FAILED"

    /**
     * Dropped because the queue was full. A bounded queue that says so is better than one that grows
     * until the phone dies: the oldest goes first, the row stays visible, and the count is honest.
     */
    const val DROPPED = "DROPPED"

    /**
     * The same event already went to this destination. Not a failure and not a retry: the twin row
     * was delivered, so sending this one would put the same message in front of her twice.
     */
    const val SUPPRESSED = "SUPPRESSED"
}

@Entity(
    tableName = "sms_dispatches",
    indices = [
        Index(value = ["status", "nextRetryAtMs"]),
        Index(value = ["status", "createdAtMs"]),
        Index(value = ["dedupeHash", "createdAtMs"]),
        Index(value = ["dedupeHash", "destinationId", "status"]),
        Index(value = ["destinationId", "channel", "status", "createdAtMs"]),
        Index(value = ["createdAtMs"])
    ]
)
data class SmsDispatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val originalSender: String,
    val matchedSection: String,
    val messageBody: String,
    val targetPhone: String,
    /** The SIM that received the message. History, shown in the log. */
    val subscriptionId: Int,
    /**
     * The SIM the shop chose for sending, or -1 for the phone's default. Kept apart from
     * [subscriptionId] so a message that arrives on the second SIM is still sent on the SIM the
     * shop pays from.
     */
    val sendSubscriptionId: Int = -1,
    val dedupeHash: String,
    /** Which destination this row is for. Dedupe and retries are per destination. */
    val destinationId: String = "",
    /** The destination's name at the time the row was written, so the log still reads after a rename. */
    val destinationLabel: String = "",
    val channel: String = DispatchChannelNames.SMS,
    val status: String = DispatchStatus.PENDING,
    val retryCount: Int = 0,
    val nextRetryAtMs: Long = 0L,
    val errorReason: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)
