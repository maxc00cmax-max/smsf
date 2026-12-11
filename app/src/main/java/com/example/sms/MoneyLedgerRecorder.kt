package com.example.sms

import com.example.data.MoneyCurrency
import com.example.data.MoneyDirection
import com.example.data.MoneyMovementEntity
import java.util.TimeZone

/**
 * Turns a captured message into a ledger row, or into nothing at all.
 *
 * Three outcomes, and the difference matters to the shop:
 * - money is stored with its amount, its fee and the time the message says it happened;
 * - a balance notice is stored as nothing, because it is expected noise and would otherwise inflate
 *   the "could not read" count;
 * - anything else is stored as SKIPPED with its reason, so the reply can say how many messages it
 *   could not read instead of quietly leaving them out.
 *
 * The provider row identity is carried through untouched: it is what makes a re-capture harmless.
 */
object MoneyLedgerRecorder {

    fun toEntity(
        body: String,
        providerIdentity: String,
        capturedAtMs: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): MoneyMovementEntity? = when (val result = VfCashParser.parse(body)) {
        is VfCashParser.Result.Money -> {
            val movement = result.movement
            MoneyMovementEntity(
                providerIdentity = providerIdentity,
                operationNumber = movement.operationNumber,
                direction = when (movement.direction) {
                    VfCashParser.Direction.RECEIVED -> MoneyDirection.RECEIVED
                    VfCashParser.Direction.SENT -> MoneyDirection.SENT
                },
                amountMinor = movement.amountMinor,
                feeMinor = movement.feeMinor,
                currency = movement.currency.ifBlank { MoneyCurrency.EGP },
                occurredAtMs = MoneyLedgerPolicy.instantOf(movement.moment, zone) ?: capturedAtMs,
                capturedAtMs = capturedAtMs,
                counterparty = movement.counterparty,
                counterpartyPhone = movement.counterpartyPhone,
                walletPhone = movement.walletPhone
            )
        }

        is VfCashParser.Result.Statement -> null

        is VfCashParser.Result.Unknown -> MoneyMovementEntity(
            providerIdentity = providerIdentity,
            operationNumber = null,
            direction = MoneyDirection.SKIPPED,
            amountMinor = 0L,
            feeMinor = null,
            currency = MoneyCurrency.EGP,
            occurredAtMs = capturedAtMs,
            capturedAtMs = capturedAtMs,
            skipReason = result.reasonArabic
        )
    }
}
