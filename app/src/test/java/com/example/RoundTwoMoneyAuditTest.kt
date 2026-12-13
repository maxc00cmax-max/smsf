package com.example

import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.MoneyDirection
import com.example.data.MoneyLedgerDao
import com.example.data.MoneyMovementEntity
import com.example.sms.MoneyLedgerPolicy
import com.example.sms.VfCashParser
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.TimeZone

/**
 * Round two: the money itself.
 *
 * What would have to break for these tests to fail:
 * - the same movement stored twice, once from the SMS and once from the notification, being counted
 *   twice in the total she reads (the write path's check is a read-then-write, so the sum is where
 *   this has to hold);
 * - a garbled line with a huge number overflowing into a negative amount that then subtracts from
 *   everything else;
 * - a total whose period reads 01/01/1970 because no reset was ever pressed, which looks like a
 *   broken number rather than "everything so far".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoundTwoMoneyAuditTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: MoneyLedgerDao

    private val base = 1_700_000_000_000L

    @Before
    fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.moneyLedgerDao()
    }

    @After
    fun closeDatabase() {
        db.close()
    }

    private fun received(identity: String, operation: String?, minor: Long, at: Long) = MoneyMovementEntity(
        providerIdentity = identity,
        operationNumber = operation,
        direction = MoneyDirection.RECEIVED,
        amountMinor = minor,
        occurredAtMs = at,
        capturedAtMs = at
    )

    @Test
    fun `one movement captured twice is counted once`() = runBlocking {
        // The same operation, arriving by two paths: different provider identities, same operation
        // number and the same instant the message states.
        dao.insertMovement(received("sms:1", "026739503118", 59_000L, base))
        dao.insertMovement(received("notif:1", "026739503118", 59_000L, base))
        // A genuinely separate movement without an operation number must still count.
        dao.insertMovement(received("sms:2", null, 1_000L, base + 1))

        val row = dao.totalsBetween(base - 1, base + 2)
        assertEquals(60_000L, row.receivedMinor)
        assertEquals(2, row.receivedCount)
    }

    @Test
    fun `a movement with no operation number is never merged with another`() = runBlocking {
        dao.insertMovement(received("sms:1", null, 5_000L, base))
        dao.insertMovement(received("sms:2", null, 5_000L, base))

        val row = dao.totalsBetween(base - 1, base + 1)
        assertEquals(10_000L, row.receivedMinor)
        assertEquals(2, row.receivedCount)
    }

    @Test
    fun `an amount that would overflow when turned into piastres is refused`() {
        // Fits in a Long as pounds, but not after multiplying by a hundred: without the guard this
        // becomes a negative amount that subtracts from every other movement in the total.
        val body = "تم تحويل 999999999999999999 جنيه لرقم 01012345678 مصاريف الخدمة 1 جنيه"
        val result = VfCashParser.parse(body)
        assertTrue(result is VfCashParser.Result.Unknown)
    }

    @Test
    fun `an amount above the believable ceiling is refused, and says why`() {
        val body = "تم تحويل 2000000000 جنيه لرقم 01012345678 مصاريف الخدمة 1 جنيه"
        val result = VfCashParser.parse(body)
        assertTrue(result is VfCashParser.Result.Unknown)
        assertEquals("مبلغ كبير بشكل غير معتاد", (result as VfCashParser.Result.Unknown).reasonArabic)
    }

    @Test
    fun `an amount just inside the cap is still read`() {
        val body = "تم تحويل 500000000 جنيه لرقم 01012345678 مصاريف الخدمة 1 جنيه"
        val result = VfCashParser.parse(body)
        assertTrue(result is VfCashParser.Result.Money)
    }

    @Test
    fun `a total with no reset yet says so instead of printing 1970`() {
        val text = MoneyLedgerPolicy.periodArabic(
            window = MoneyLedgerPolicy.Window(fromMs = 0L, toMs = base),
            zone = TimeZone.getTimeZone("Africa/Cairo")
        )
        assertTrue(text.contains("أول رسالة محسوبة"))
        assertTrue(!text.contains("1970"))
    }

    @Test
    fun `a total after a reset still prints the real period`() {
        val text = MoneyLedgerPolicy.periodArabic(
            window = MoneyLedgerPolicy.Window(fromMs = base, toMs = base + 3_600_000L),
            zone = TimeZone.getTimeZone("Africa/Cairo")
        )
        assertTrue(text.startsWith("من "))
        assertTrue(text.contains("إلى"))
        assertTrue(!text.contains("أول رسالة محسوبة"))
    }
}
