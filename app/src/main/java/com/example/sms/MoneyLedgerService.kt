package com.example.sms

import com.example.data.MoneyBaselineEntity
import com.example.data.MoneyCurrency
import com.example.data.MoneyDirection
import com.example.data.MoneyLedgerDao
import java.util.TimeZone

/**
 * The totals as the bot reports them.
 *
 * Every reply is recomputed from stored rows between the current baseline and now, so a reset only
 * moves where counting starts: nothing is deleted, and a repeated request cannot double count. The
 * window is stated in the reply, because a number without its period means nothing.
 */
class MoneyLedgerService(
    private val dao: MoneyLedgerDao,
    private val zone: TimeZone = TimeZone.getDefault(),
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    suspend fun window(direction: VfCashParser.Direction): MoneyLedgerPolicy.Window {
        val from = dao.currentBaseline(entityDirection(direction)) ?: 0L
        return MoneyLedgerPolicy.Window(from, nowMs())
    }

    suspend fun totalsReply(direction: VfCashParser.Direction): String {
        val window = window(direction)
        val row = dao.totalsBetween(window.fromMs, window.toMs)
        val totals = VfCashParser.Totals(
            currency = MoneyCurrency.EGP,
            receivedMinor = row.receivedMinor,
            receivedCount = row.receivedCount,
            sentPrincipalMinor = row.sentPrincipalMinor,
            sentCount = row.sentCount,
            feeMinor = row.feeMinor,
            skippedCount = row.skippedCount,
            mixedCurrencies = row.otherCurrencyCount > 0
        )
        return MoneyLedgerPolicy.replyArabic(direction, totals, window, zone)
    }

    /** A reset is a new baseline row. Every earlier row stays, so the old period is still readable. */
    suspend fun resetBaseline(direction: VfCashParser.Direction) {
        val now = nowMs()
        dao.insertBaseline(
            MoneyBaselineEntity(direction = entityDirection(direction), baselineMs = now, createdAtMs = now)
        )
    }

    private fun entityDirection(direction: VfCashParser.Direction): String = when (direction) {
        VfCashParser.Direction.RECEIVED -> MoneyDirection.RECEIVED
        VfCashParser.Direction.SENT -> MoneyDirection.SENT
    }
}
