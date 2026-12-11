package com.example

import com.example.data.MoneyDirection
import com.example.sms.MoneyLedgerRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * From a captured message to a ledger row. The two things that must never happen: a balance notice
 * counted as money or as a failure, and a message stored without the provider row identity that makes
 * re-capture harmless.
 */
class MoneyLedgerRecorderTest {

    private val cairo = TimeZone.getTimeZone("Africa/Cairo")
    private val capturedAt = 1_800_000_000_000L

    private val transferOut = "تم تحويل 590 جنيه لرقم 01211780776 مصاريف الخدمة 2.95 جنيه " +
        "رصيد حسابك فى فودافون كاش الحالي 2.10.\n" +
        "تاريخ العملية 22:55 26-12-10 :\n" +
        "رقم العملية 026733953096 :"

    private val received = "تم استلام مبلغ 50.00 جنيه من رقم 01284996530 المسجل بإسم وفاء عبدالمالك محمد مرسى " +
        "على رقم محفظتك  01065743176.\n" +
        "تاريخ العملية: 04:04 26-12-11\n" +
        "رقم العملية: 026739503118"

    private val balanceNotice = "رصيد حسابك في فودافون كاش الحالي 6.10 جنيه.\n" +
        "تاريخ العملية: 22:57 26-12-10\n" +
        "رقم العملية: 026734018701."

    @Test
    fun `a transfer out becomes a sent row with its fee and its own time`() {
        val row = MoneyLedgerRecorder.toEntity(transferOut, "inbox:1:1:1", capturedAt, cairo)!!
        assertEquals(MoneyDirection.SENT, row.direction)
        assertEquals(590_00L, row.amountMinor)
        assertEquals(2_95L, row.feeMinor)
        assertEquals("026733953096", row.operationNumber)
        assertEquals("inbox:1:1:1", row.providerIdentity)
        assertEquals("01211780776", row.counterpartyPhone)

        val calendar = Calendar.getInstance(cairo)
        calendar.timeInMillis = row.occurredAtMs
        assertEquals(10, calendar.get(Calendar.DAY_OF_MONTH))
        assertEquals(22, calendar.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `a received message becomes a received row with the sender and the wallet`() {
        val row = MoneyLedgerRecorder.toEntity(received, "inbox:1:2:1", capturedAt, cairo)!!
        assertEquals(MoneyDirection.RECEIVED, row.direction)
        assertEquals(50_00L, row.amountMinor)
        assertNull(row.feeMinor)
        assertEquals("01284996530", row.counterpartyPhone)
        assertEquals("01065743176", row.walletPhone)
        assertTrue(row.counterparty.orEmpty().contains("وفاء"))
    }

    @Test
    fun `a balance notice is stored as nothing, not as a failure`() {
        assertNull(MoneyLedgerRecorder.toEntity(balanceNotice, "inbox:1:3:1", capturedAt, cairo))
    }

    @Test
    fun `an unreadable message is stored as skipped with its reason`() {
        val row = MoneyLedgerRecorder.toEntity("كود التحقق 1234", "inbox:1:4:1", capturedAt, cairo)!!
        assertEquals(MoneyDirection.SKIPPED, row.direction)
        assertEquals(0L, row.amountMinor)
        assertEquals(capturedAt, row.occurredAtMs)
        assertTrue(row.skipReason.orEmpty().isNotBlank())
    }

    @Test
    fun `a message with no readable date still stores, using the capture time`() {
        val noDate = "تم تحويل 590 جنيه لرقم 01211780776 مصاريف الخدمة 2.95 جنيه"
        val row = MoneyLedgerRecorder.toEntity(noDate, "inbox:1:5:1", capturedAt, cairo)!!
        assertEquals(capturedAt, row.occurredAtMs)
        assertNull(row.operationNumber)
        assertEquals(590_00L, row.amountMinor)
    }
}
