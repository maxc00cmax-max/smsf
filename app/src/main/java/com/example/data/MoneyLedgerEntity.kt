package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One message that has been read as money, or read and deliberately skipped.
 *
 * The row is keyed by the provider's own row identity, the same key the dispatch queue uses, so a
 * re-capture or a restart cannot count the same message twice. The operation number is a second
 * guard: the same movement arriving by two paths is one movement.
 *
 * Skipped messages are stored too, with no amount and a reason, so a reply can say how many messages
 * it could not read instead of quietly leaving them out.
 */
@Entity(
    tableName = "money_movements",
    indices = [
        Index(value = ["providerIdentity"], unique = true),
        Index(value = ["occurredAtMs"]),
        Index(value = ["operationNumber"])
    ]
)
data class MoneyMovementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val providerIdentity: String,
    val operationNumber: String? = null,
    /** RECEIVED, SENT or SKIPPED. */
    val direction: String,
    /** Piastres, whole numbers only: no total can drift by a fraction of a pound. */
    val amountMinor: Long = 0L,
    val feeMinor: Long? = null,
    val currency: String = MoneyCurrency.EGP,
    /** When the message says it happened. Falls back to capture time when the message carries no date. */
    val occurredAtMs: Long = 0L,
    val capturedAtMs: Long = System.currentTimeMillis(),
    val counterparty: String? = null,
    val counterpartyPhone: String? = null,
    val walletPhone: String? = null,
    val skipReason: String? = null
)

object MoneyDirection {
    const val RECEIVED = "RECEIVED"
    const val SENT = "SENT"
    const val SKIPPED = "SKIPPED"
}

object MoneyCurrency {
    const val EGP = "EGP"
}

/**
 * A baseline is a timestamp, not a delete. Pressing reset inserts a row; the newest row for a
 * direction is where counting starts, and every older row keeps the period before it recoverable.
 */
@Entity(
    tableName = "money_baselines",
    indices = [Index(value = ["direction", "createdAtMs"])]
)
data class MoneyBaselineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val direction: String,
    val baselineMs: Long,
    val createdAtMs: Long = System.currentTimeMillis()
)

/** The totals for one window, summed in SQL so no figure is held in memory and drifts. */
data class MoneyTotalsRow(
    val receivedMinor: Long = 0L,
    val receivedCount: Int = 0,
    val sentPrincipalMinor: Long = 0L,
    val sentCount: Int = 0,
    val feeMinor: Long = 0L,
    val skippedCount: Int = 0,
    val otherCurrencyCount: Int = 0
)
