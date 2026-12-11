package com.example

import com.example.sms.MoneyLedgerPolicy
import com.example.sms.VfCashParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * The two totals and the sentence she reads. A reset moves a baseline; it never deletes, and the
 * period in the reply is what makes the number mean something.
 */
class MoneyLedgerPolicyTest {

    private val cairo = TimeZone.getTimeZone("Africa/Cairo")

    private val transferOut = "تم تحويل 590 جنيه لرقم 01211780776 مصاريف الخدمة 2.95 جنيه " +
        "رصيد حسابك فى فودافون كاش الحالي 2.10.\n" +
        "تاريخ العملية 22:55 26-12-10 :\n" +
        "رقم العملية 026733953096 :\n" +
        "  حول فلوس لأي محفظة وزود فرصك تكسب قسيمة شراء بقيمة 1000ج!"

    private val received = "تم استلام مبلغ 50.00 جنيه من رقم 01284996530 المسجل بإسم وفاء عبدالمالك محمد مرسى " +
        "على رقم محفظتك  01065743176.\n" +
        "رصيدك الحالي: 152.10 جنيه\n" +
        "تاريخ العملية: 04:04 26-12-11\n" +
        "رقم العملية: 026739503118"

    private fun instant(moment: VfCashParser.Moment?) = MoneyLedgerPolicy.instantOf(moment, cairo)

    @Test
    fun `the message date becomes an instant in the shop's timezone`() {
        val millis = instant(VfCashParser.Moment(2026, 12, 10, 22, 55))!!
        val calendar = Calendar.getInstance(cairo)
        calendar.timeInMillis = millis
        assertEquals(2026, calendar.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, calendar.get(Calendar.MONTH))
        assertEquals(10, calendar.get(Calendar.DAY_OF_MONTH))
        assertEquals(22, calendar.get(Calendar.HOUR_OF_DAY))
        assertEquals(55, calendar.get(Calendar.MINUTE))
    }

    @Test
    fun `amounts are shown with the piastres and grouped thousands`() {
        assertEquals("590.00 جنيه", MoneyLedgerPolicy.amountArabic(590_00L))
        assertEquals("1,240.00 جنيه", MoneyLedgerPolicy.amountArabic(1_240_00L))
        assertEquals("6.20 جنيه", MoneyLedgerPolicy.amountArabic(6_20L))
        assertEquals("0.05 جنيه", MoneyLedgerPolicy.amountArabic(5L))
    }

    @Test
    fun `the period is stated from the baseline to now`() {
        val from = instant(VfCashParser.Moment(2026, 12, 10, 22, 55))!!
        val to = instant(VfCashParser.Moment(2026, 12, 11, 4, 30))!!
        val text = MoneyLedgerPolicy.periodArabic(MoneyLedgerPolicy.Window(from, to), cairo)
        assertTrue(text, text.contains("من 10/12/2026 22:55"))
        assertTrue(text, text.contains("إلى 11/12/2026 04:30"))
    }

    @Test
    fun `a movement before the baseline is out of the window and after it is in`() {
        val baseline = instant(VfCashParser.Moment(2026, 12, 10, 23, 0))!!
        val window = MoneyLedgerPolicy.Window(baseline, instant(VfCashParser.Moment(2026, 12, 11, 5, 0))!!)
        assertFalse(MoneyLedgerPolicy.inWindow(instant(VfCashParser.Moment(2026, 12, 10, 22, 55)), window))
        assertTrue(MoneyLedgerPolicy.inWindow(instant(VfCashParser.Moment(2026, 12, 11, 4, 4)), window))
        assertFalse(MoneyLedgerPolicy.inWindow(null, window))
    }

    @Test
    fun `the received reply names the count, the amount and the period`() {
        val totals = VfCashParser.totals(listOf(VfCashParser.parse(received)))
        val window = MoneyLedgerPolicy.Window(
            instant(VfCashParser.Moment(2026, 12, 1, 0, 0))!!,
            instant(VfCashParser.Moment(2026, 12, 11, 5, 0))!!
        )
        val reply = MoneyLedgerPolicy.replyArabic(VfCashParser.Direction.RECEIVED, totals, window, cairo)
        assertTrue(reply, reply.contains("المستلم: 50.00 جنيه من 1 رسالة"))
        assertTrue(reply, reply.contains("الفترة:"))
        assertFalse(reply, reply.contains("مصاريف"))
    }

    @Test
    fun `the sent reply keeps the fee and the outflow apart`() {
        val totals = VfCashParser.totals(listOf(VfCashParser.parse(transferOut)))
        val window = MoneyLedgerPolicy.Window(
            instant(VfCashParser.Moment(2026, 12, 1, 0, 0))!!,
            instant(VfCashParser.Moment(2026, 12, 11, 5, 0))!!
        )
        val reply = MoneyLedgerPolicy.replyArabic(VfCashParser.Direction.SENT, totals, window, cairo)
        assertTrue(reply, reply.contains("المحوّل: 590.00 جنيه من 1 رسالة"))
        assertTrue(reply, reply.contains("مصاريف الخدمة: 2.95 جنيه"))
        assertTrue(reply, reply.contains("الإجمالي الخارج: 592.95 جنيه"))
    }

    @Test
    fun `skipped messages are named in the reply, never folded into the total`() {
        val totals = VfCashParser.totals(
            listOf(VfCashParser.parse(received), VfCashParser.parse("تم سحب 300 جنيه"))
        )
        val window = MoneyLedgerPolicy.Window(0L, Long.MAX_VALUE)
        val reply = MoneyLedgerPolicy.replyArabic(VfCashParser.Direction.RECEIVED, totals, window, cairo)
        assertTrue(reply, reply.contains("50.00 جنيه من 1 رسالة"))
        assertTrue(reply, reply.contains("1 رسالة مش مفهومة"))
    }
}
