package com.example

import com.example.sms.MoneyLedgerPolicy
import com.example.sms.VfCashParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/**
 * Round one: the money math, attacked on purpose.
 *
 * What would have to break for these tests to fail: an amount with a thousands separator or Arabic
 * digits being read as a smaller number, three decimal places being rounded into a total, the
 * marketing tail contributing an amount, the fee being folded into the principal, a repeated
 * operation number counting twice, or a mixed-currency set being printed as one number.
 */
class Round1MoneyMathAuditTest {

    private val cairo = TimeZone.getTimeZone("Africa/Cairo")
    private val window = MoneyLedgerPolicy.Window(fromMs = 0L, toMs = 1_700_000_000_000L)

    private fun reply(direction: VfCashParser.Direction, totals: VfCashParser.Totals) =
        MoneyLedgerPolicy.replyArabic(direction, totals, window, cairo)

    @Test
    fun `a thousands separator is skipped, never read as the smaller number`() {
        val result = VfCashParser.parse(
            "تم تحويل 1,240 جنيه لرقم 01012345678 مصاريف الخدمة 6.20 جنيه"
        )
        assertTrue("a comma amount must not be read as 240: $result", result is VfCashParser.Result.Unknown)
    }

    @Test
    fun `arabic-indic digits are skipped rather than guessed`() {
        val result = VfCashParser.parse("تم تحويل ٥٩٠ جنيه لرقم 01012345678 مصاريف الخدمة ٦ جنيه")
        assertTrue(result.toString(), result is VfCashParser.Result.Unknown)
    }

    @Test
    fun `three decimal places are refused, not rounded`() {
        val result = VfCashParser.parse(
            "تم تحويل 590.123 جنيه لرقم 01012345678 مصاريف الخدمة 6.20 جنيه"
        )
        assertTrue(result.toString(), result is VfCashParser.Result.Unknown)
    }

    @Test
    fun `the marketing tail can never contribute an amount`() {
        val body = "تم تحويل 590 جنيه لرقم 01012345678 مصاريف الخدمة 6.20 جنيه رقم العملية: 123456789 " +
            "حول فلوس لأي محفظة واكسب 1000ج كاش باك تم تحويل 9999 جنيه لرقم 01000000000"
        val result = VfCashParser.parse(body)
        assertTrue(result.toString(), result is VfCashParser.Result.Money)
        val movement = (result as VfCashParser.Result.Money).movement
        assertEquals(590_00L, movement.amountMinor)
        assertEquals(6_20L, movement.feeMinor)
    }

    @Test
    fun `the fee is never folded into the principal`() {
        val result = VfCashParser.parse(
            "تم تحويل 590 جنيه لرقم 01012345678 مصاريف الخدمة 6.20 جنيه رقم العملية: 555666777"
        ) as VfCashParser.Result.Money
        assertEquals(590_00L, result.movement.amountMinor)
        assertEquals(592_20L, result.movement.totalOutflowMinor)

        val text = reply(VfCashParser.Direction.SENT, VfCashParser.totals(listOf(result)))
        assertTrue(text, text.contains("المحوّل: 590.00 جنيه من 1 رسالة"))
        assertTrue(text, text.contains("مصاريف الخدمة: 6.20 جنيه"))
        assertTrue(text, text.contains("الإجمالي الخارج: 592.20 جنيه"))
    }

    @Test
    fun `the same operation number twice counts once`() {
        val body = "تم تحويل 100 جنيه لرقم 01012345678 مصاريف الخدمة 1 جنيه رقم العملية: 999888777"
        val first = VfCashParser.parse(body)
        val second = VfCashParser.parse(body)
        val totals = VfCashParser.totals(listOf(first, second))
        assertEquals(1, totals.sentCount)
        assertEquals(100_00L, totals.sentPrincipalMinor)
    }

    @Test
    fun `a mixed set of currencies is refused, not printed as one number`() {
        val egp = VfCashParser.Totals(receivedMinor = 50_00L, receivedCount = 1)
        val mixed = egp.copy(mixedCurrencies = true)
        val text = reply(VfCashParser.Direction.RECEIVED, mixed)
        assertFalse("a mixed total must carry no figure at all: $text", text.contains("جنيه"))
        assertTrue(text, text.contains("ما ينفعش أطلع رقم واحد منها"))
        assertTrue(text, text.contains("العدد: 1 رسالة"))
    }

    @Test
    fun `a fee larger than the principal is reported as stated, not clamped`() {
        val totals = VfCashParser.Totals(sentPrincipalMinor = 10_00L, sentCount = 1, feeMinor = 25_00L)
        val text = reply(VfCashParser.Direction.SENT, totals)
        assertTrue(text, text.contains("المحوّل: 10.00 جنيه"))
        assertTrue(text, text.contains("الإجمالي الخارج: 35.00 جنيه"))
    }
}
