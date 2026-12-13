package com.example

import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.MoneyBaselineEntity
import com.example.data.MoneyDirection
import com.example.data.MoneyLedgerDao
import com.example.data.MoneyMovementEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The ledger table itself: what makes a row unique, how a reset behaves, and whether a total is
 * summed from stored rows rather than from anything held in memory.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoneyLedgerDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: MoneyLedgerDao

    private val day = 24L * 60L * 60L * 1000L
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

    private fun movement(
        identity: String,
        direction: String,
        amountMinor: Long,
        feeMinor: Long? = null,
        operationNumber: String? = null,
        atMs: Long = base
    ) = MoneyMovementEntity(
        providerIdentity = identity,
        operationNumber = operationNumber,
        direction = direction,
        amountMinor = amountMinor,
        feeMinor = feeMinor,
        occurredAtMs = atMs
    )

    @Test
    fun `the same provider row stored twice counts once`() = runBlocking {
        val row = movement("inbox:1:1:1", MoneyDirection.RECEIVED, 50_00L, operationNumber = "026739503118")
        dao.insertMovement(row)
        dao.insertMovement(row.copy(id = 0))
        val totals = dao.totalsBetween(0L, Long.MAX_VALUE)
        assertEquals(50_00L, totals.receivedMinor)
        assertEquals(1, totals.receivedCount)
    }

    @Test
    fun `principal and fees are summed separately`() = runBlocking {
        dao.insertMovement(movement("inbox:1:2:1", MoneyDirection.SENT, 590_00L, 2_95L, "026733953096"))
        dao.insertMovement(movement("inbox:1:3:1", MoneyDirection.SENT, 650_00L, 3_25L, "026697365838"))
        dao.insertMovement(movement("inbox:1:4:1", MoneyDirection.RECEIVED, 50_00L, operationNumber = "026739503118"))
        val totals = dao.totalsBetween(0L, Long.MAX_VALUE)
        assertEquals(1_240_00L, totals.sentPrincipalMinor)
        assertEquals(2, totals.sentCount)
        assertEquals(6_20L, totals.feeMinor)
        assertEquals(50_00L, totals.receivedMinor)
        assertEquals(1, totals.receivedCount)
    }

    @Test
    fun `skipped rows are counted and never summed`() = runBlocking {
        dao.insertMovement(movement("inbox:1:5:1", MoneyDirection.SKIPPED, 0L).copy(skipReason = "صيغة مش معروفة"))
        dao.insertMovement(movement("inbox:1:6:1", MoneyDirection.RECEIVED, 50_00L, operationNumber = "026739503118"))
        val totals = dao.totalsBetween(0L, Long.MAX_VALUE)
        assertEquals(1, totals.skippedCount)
        assertEquals(50_00L, totals.receivedMinor)
        assertEquals(1, totals.receivedCount)
    }

    @Test
    fun `a reset moves the baseline, keeps the old one and leaves every row in place`() = runBlocking {
        dao.insertMovement(movement("inbox:1:7:1", MoneyDirection.RECEIVED, 50_00L, operationNumber = "a", atMs = base))
        dao.insertMovement(
            movement("inbox:1:8:1", MoneyDirection.RECEIVED, 70_00L, operationNumber = "b", atMs = base + day)
        )
        dao.insertBaseline(
            MoneyBaselineEntity(direction = MoneyDirection.RECEIVED, baselineMs = base + day, createdAtMs = base + day)
        )

        assertEquals(base + day, dao.currentBaseline(MoneyDirection.RECEIVED))
        assertEquals(1, dao.baselines().size)
        assertEquals(2, dao.movementsBetween(0L, Long.MAX_VALUE).size)

        val afterReset = dao.totalsBetween(base + day, Long.MAX_VALUE)
        assertEquals(70_00L, afterReset.receivedMinor)
        assertEquals(1, afterReset.receivedCount)

        dao.insertBaseline(
            MoneyBaselineEntity(direction = MoneyDirection.RECEIVED, baselineMs = base + 2 * day, createdAtMs = base + 2 * day)
        )
        assertEquals(base + 2 * day, dao.currentBaseline(MoneyDirection.RECEIVED))
        assertEquals(2, dao.baselines().size)
        assertEquals(2, dao.movementsBetween(0L, Long.MAX_VALUE).size)
    }

    @Test
    fun `a baseline for one direction does not move the other`() = runBlocking {
        dao.insertBaseline(MoneyBaselineEntity(direction = MoneyDirection.RECEIVED, baselineMs = base, createdAtMs = base))
        assertEquals(base, dao.currentBaseline(MoneyDirection.RECEIVED))
        assertNull(dao.currentBaseline(MoneyDirection.SENT))
    }

    @Test
    fun `an unknown operation number is still stored, because the provider row is the key`() = runBlocking {
        dao.insertMovement(movement("inbox:1:9:1", MoneyDirection.RECEIVED, 50_00L))
        assertEquals(0, dao.countByOperationNumber("026739503118"))
        val totals = dao.totalsBetween(0L, Long.MAX_VALUE)
        assertEquals(1, totals.receivedCount)
        assertTrue(dao.movementsBetween(0L, Long.MAX_VALUE).single().operationNumber == null)
    }

    @Test
    fun `a burst of money messages counts every movement once, and a resend adds nothing`() = runBlocking {
        // Round six: her money under a burst. Fifty real movements, then the same ten provider rows
        // delivered again by the carrier. The database itself refuses the second copy of a provider
        // row, so a resend cannot become a second payment even if two paths race to write it.
        (1..50).forEach { n ->
            dao.insertMovement(
                movement("inbox:burst:$n", MoneyDirection.RECEIVED, amountMinor = 250_00L, operationNumber = "OP$n")
            )
        }
        // Room answers -1 for an insert it ignored, so the refusal is visible to the caller rather
        // than being an exception the writer would have to catch.
        var refused = 0
        (1..10).forEach { n ->
            val inserted = dao.insertMovement(
                movement("inbox:burst:$n", MoneyDirection.RECEIVED, amountMinor = 250_00L, operationNumber = "OP$n")
            )
            if (inserted == -1L) refused++
        }

        assertEquals("every resend was ignored by the database", 10, refused)
        assertEquals("fifty movements, not sixty", 50, dao.movementsBetween(0L, Long.MAX_VALUE).size)
        val totals = dao.totalsBetween(0L, Long.MAX_VALUE)
        assertEquals("fifty payments of 250", 50 * 250_00L, totals.receivedMinor)
        assertEquals(50, totals.receivedCount)
    }
}
