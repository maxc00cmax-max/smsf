package com.example

import com.example.sms.VfCashParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Her four real messages, exactly as they arrived, are the fixture. Two formats exist and only these
 * two are understood: money received, and transfer out. Everything else is skipped and counted.
 *
 * The two ways this could produce a wrong number, both covered here: the marketing tail advertises
 * "1000ج" and "100ج" cashback, and every message carries a balance that is not money moved.
 */
class VfCashParserTest {

    private val transferOut1 = "تم تحويل 590 جنيه لرقم 01211780776 مصاريف الخدمة 2.95 جنيه " +
        "رصيد حسابك فى فودافون كاش الحالي 2.10.\n" +
        "تاريخ العملية 22:55 26-12-10 :\n" +
        "رقم العملية 026733953096 :\n" +
        "  حول فلوس لأي محفظة وزود فرصك تكسب قسيمة شراء بقيمة 1000ج! وكمان ممكن يجيلك لحد 100ج كاش باك. " +
        "http://vf.eg/vfcash?id=money_transfer"

    private val transferOut2 = "تم تحويل 650 جنيه لرقم 0101385756 مصاريف الخدمة 3.25 جنيه " +
        "رصيد حسابك فى فودافون كاش الحالي 0.05.\n" +
        "تاريخ العملية 23:40 26-12-09 :\n" +
        "رقم العملية 026697365838 :\n" +
        "  حول فلوس لأي محفظة وزود فرصك تكسب قسيمة شراء بقيمة 1000ج! وكمان ممكن يجيلك لحد 100ج كاش باك. " +
        "http://vf.eg/vfcash?id=money_transfer"

    private val received1 = "تم استلام مبلغ 50.00 جنيه من رقم 01284996530 المسجل بإسم وفاء عبدالمالك محمد مرسى " +
        "على رقم محفظتك  01065743176.\n" +
        "رصيدك الحالي: 152.10 جنيه\n" +
        "تاريخ العملية: 04:04 26-12-11\n" +
        "رقم العملية: 026739503118\n" +
        "تابع كل مصروفاتك من تاريخ المعاملات على أبلكيشن أنا فودافون http://vf.eg/vfcash"

    private val received2 = "تم استلام مبلغ 50.00 جنيه من رقم 01220018749 المسجل بإسم حسين جابر عباس على السيد على " +
        "على رقم محفظتك  01065743176.\n" +
        "رصيدك الحالي: 595.05 جنيه\n" +
        "تاريخ العملية: 22:49 26-12-10\n" +
        "رقم العملية: 026733761059\n" +
        "تابع كل مصروفاتك من تاريخ المعاملات على أبلكيشن أنا فودافون http://vf.eg/vfcash"

    private val balanceNotice = "رصيد حسابك في فودافون كاش الحالي 6.10 جنيه.\n" +
        "تاريخ العملية: 22:57 26-12-10\n" +
        "رقم العملية: 026734018701.\n" +
        "دلوقتي تقدر تتابع المتبقي من الحد اليومي والشهري لمحفظتك بسهولة من خلال: " +
        "http://vf.eg/vfcash?id=WalletLimits"

    private fun money(body: String): VfCashParser.Movement {
        val result = VfCashParser.parse(body)
        assertTrue("expected money, got $result", result is VfCashParser.Result.Money)
        return (result as VfCashParser.Result.Money).movement
    }

    @Test
    fun `the four real messages total one hundred received and twelve forty sent, with the fees apart`() {
        val totals = VfCashParser.totals(
            listOf(transferOut1, transferOut2, received1, received2).map { VfCashParser.parse(it) }
        )
        assertEquals(100_00L, totals.receivedMinor)
        assertEquals(2, totals.receivedCount)
        assertEquals(1_240_00L, totals.sentPrincipalMinor)
        assertEquals(2, totals.sentCount)
        assertEquals(6_20L, totals.feeMinor)
        assertEquals(0, totals.skippedCount)
        assertEquals("EGP", totals.currency)
        assertFalse(totals.mixedCurrencies)
    }

    @Test
    fun `the marketing cashback figures never reach a total`() {
        val movement = money(transferOut1)
        assertEquals(590_00L, movement.amountMinor)
        assertEquals(2_95L, movement.feeMinor)
        assertEquals(592_95L, movement.totalOutflowMinor)
    }

    @Test
    fun `the balance line is never counted as money moved`() {
        val totals = VfCashParser.totals(listOf(VfCashParser.parse(received1)))
        assertEquals(50_00L, totals.receivedMinor)
        assertEquals(0L, totals.sentPrincipalMinor)
    }

    @Test
    fun `both amount shapes parse the same way`() {
        assertEquals(590_00L, money(transferOut1).amountMinor)
        assertEquals(50_00L, money(received1).amountMinor)
        assertEquals(5_00L, VfCashParser.minorUnits("5"))
        assertEquals(5_50L, VfCashParser.minorUnits("5.5"))
        assertEquals(5_05L, VfCashParser.minorUnits("5.05"))
        assertNull(VfCashParser.minorUnits("abc"))
    }

    @Test
    fun `the outbound message keeps recipient, fee and operation number apart`() {
        val movement = money(transferOut2)
        assertEquals(VfCashParser.Direction.SENT, movement.direction)
        assertEquals("0101385756", movement.counterpartyPhone)
        assertNull(movement.counterparty)
        assertEquals(650_00L, movement.amountMinor)
        assertEquals(3_25L, movement.feeMinor)
        assertEquals("026697365838", movement.operationNumber)
        assertNull(movement.walletPhone)
    }

    @Test
    fun `the received message keeps the sender name and the wallet it landed on`() {
        val movement = money(received2)
        assertEquals(VfCashParser.Direction.RECEIVED, movement.direction)
        assertEquals("01220018749", movement.counterpartyPhone)
        assertTrue(movement.counterparty.orEmpty().contains("حسين جابر عباس"))
        assertEquals("01065743176", movement.walletPhone)
        assertEquals(50_00L, movement.amountMinor)
        assertNull(movement.feeMinor)
        assertEquals("026733761059", movement.operationNumber)
    }

    @Test
    fun `the message date is read as year, month, day, hour and minute`() {
        assertEquals(VfCashParser.Moment(2026, 12, 10, 22, 55), money(transferOut1).moment)
        assertEquals(VfCashParser.Moment(2026, 12, 9, 23, 40), money(transferOut2).moment)
        assertEquals(VfCashParser.Moment(2026, 12, 11, 4, 4), money(received1).moment)
        assertNotNull(money(received1).moment)
    }

    @Test
    fun `a balance notice is understood and is not money`() {
        val result = VfCashParser.parse(balanceNotice)
        assertTrue(result is VfCashParser.Result.Statement)
    }

    @Test
    fun `anything else is skipped and counted, never guessed`() {
        val unknown = listOf(
            "تم سداد 200 جنيه لفاتورة الكهرباء",
            "تم سحب 300 جنيه من ماكينة الصراف",
            "كود التحقق 1234",
            "",
            "تم تحويل 590 جنيه من غير مصاريف"
        )
        unknown.forEach { body ->
            val result = VfCashParser.parse(body)
            assertTrue("$body should be unknown, was $result", result is VfCashParser.Result.Unknown)
        }
        val totals = VfCashParser.totals(unknown.map { VfCashParser.parse(it) })
        assertEquals(0L, totals.receivedMinor)
        assertEquals(0L, totals.sentPrincipalMinor)
        assertEquals(unknown.size, totals.skippedCount)
    }

    @Test
    fun `the same operation number twice is one movement`() {
        val totals = VfCashParser.totals(
            listOf(transferOut1, transferOut1, received1, received1).map { VfCashParser.parse(it) }
        )
        assertEquals(590_00L, totals.sentPrincipalMinor)
        assertEquals(1, totals.sentCount)
        assertEquals(50_00L, totals.receivedMinor)
        assertEquals(1, totals.receivedCount)
    }
}
