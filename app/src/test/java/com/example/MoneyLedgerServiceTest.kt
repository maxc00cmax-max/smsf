package com.example

import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.MoneyDirection
import com.example.data.MoneyMovementEntity
import com.example.sms.MoneyLedgerService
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
 * What the bot answers, from stored rows. The number in the reply must be the number in the table, and
 * a reset must move the window without removing anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoneyLedgerServiceTest {

    private lateinit var db: AppDatabase
    private val cairo = TimeZone.getTimeZone("Africa/Cairo")
    private val now = 1_700_000_000_000L
    private val hour = 60L * 60L * 1000L

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun close() {
        db.close()
    }

    private fun service() = MoneyLedgerService(db.moneyLedgerDao(), cairo) { now }

    private suspend fun seed() {
        val dao = db.moneyLedgerDao()
        dao.insertMovement(
            MoneyMovementEntity(
                providerIdentity = "inbox:1:1:1",
                direction = MoneyDirection.RECEIVED,
                amountMinor = 50_00L,
                occurredAtMs = now - 2 * hour
            )
        )
        dao.insertMovement(
            MoneyMovementEntity(
                providerIdentity = "inbox:1:2:1",
                direction = MoneyDirection.SENT,
                amountMinor = 590_00L,
                feeMinor = 2_95L,
                occurredAtMs = now - hour
            )
        )
        dao.insertMovement(
            MoneyMovementEntity(
                providerIdentity = "inbox:1:3:1",
                direction = MoneyDirection.SKIPPED,
                skipReason = "صيغة مش معروفة",
                occurredAtMs = now - hour
            )
        )
    }

    @Test
    fun `the received reply is the stored total, with its period`() = runBlocking {
        seed()
        val reply = service().totalsReply(VfCashParser.Direction.RECEIVED)
        assertTrue(reply, reply.contains("المستلم: 50.00 جنيه من 1 رسالة"))
        assertTrue(reply, reply.contains("الفترة:"))
        assertTrue(reply, reply.contains("1 رسالة مش مفهومة"))
    }

    @Test
    fun `the sent reply keeps the fee under the principal`() = runBlocking {
        seed()
        val reply = service().totalsReply(VfCashParser.Direction.SENT)
        assertTrue(reply, reply.contains("المحوّل: 590.00 جنيه من 1 رسالة"))
        assertTrue(reply, reply.contains("مصاريف الخدمة: 2.95 جنيه"))
        assertTrue(reply, reply.contains("الإجمالي الخارج: 592.95 جنيه"))
    }

    @Test
    fun `a reset starts the count again and deletes nothing`() = runBlocking {
        seed()
        service().resetBaseline(VfCashParser.Direction.RECEIVED)

        val reply = service().totalsReply(VfCashParser.Direction.RECEIVED)
        assertTrue(reply, reply.contains("المستلم: 0.00 جنيه من 0 رسالة"))

        assertEquals(3, db.moneyLedgerDao().movementsBetween(0L, Long.MAX_VALUE).size)
        val sent = service().totalsReply(VfCashParser.Direction.SENT)
        assertTrue(sent, sent.contains("590.00 جنيه من 1 رسالة"))
    }

    @Test
    fun `a movement after the reset counts again`() = runBlocking {
        seed()
        service().resetBaseline(VfCashParser.Direction.RECEIVED)
        db.moneyLedgerDao().insertMovement(
            MoneyMovementEntity(
                providerIdentity = "inbox:1:4:1",
                direction = MoneyDirection.RECEIVED,
                amountMinor = 70_00L,
                occurredAtMs = now
            )
        )
        val reply = service().totalsReply(VfCashParser.Direction.RECEIVED)
        assertTrue(reply, reply.contains("المستلم: 70.00 جنيه من 1 رسالة"))
    }
}
