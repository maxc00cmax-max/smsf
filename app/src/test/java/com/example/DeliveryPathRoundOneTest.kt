package com.example

import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.DispatchStatus
import com.example.data.SmsDispatchEntity
import com.example.sms.AttemptOutcome
import com.example.sms.DispatchOrdering
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Round one of the audit: the delivery path itself.
 *
 * The inline send on capture and the background drain can now run at the same time. The only thing
 * that keeps that from sending one message twice is an atomic claim on the row, so the claim is
 * tested against the real table rather than against a decision function.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeliveryPathRoundOneTest {

    private lateinit var db: AppDatabase
    private val now = 1_700_000_000_000L

    @Before
    fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDatabase() = db.close()

    private suspend fun insertRow(status: String = DispatchStatus.PENDING): Long =
        db.smsDispatchDao().insert(
            SmsDispatchEntity(
                originalSender = "VF-Cash",
                matchedSection = "VF-Cash",
                messageBody = "تم إيداع 100 جنيه",
                targetPhone = "",
                subscriptionId = 1,
                dedupeHash = "h1",
                destinationId = "b1",
                destinationLabel = "بوت",
                channel = "TELEGRAM",
                status = status,
                createdAtMs = now,
                updatedAtMs = now
            )
        )

    @Test
    fun onlyOneSenderCanClaimARow() = runBlocking {
        val dao = db.smsDispatchDao()
        val id = insertRow()

        assertEquals("the first claim wins", 1, dao.claimForSend(id, now))
        assertEquals("a second claim must be refused", 0, dao.claimForSend(id, now + 1L))
        assertEquals(DispatchStatus.SENDING, dao.getById(id)?.status)
    }

    @Test
    fun aRowThatIsAlreadyFinishedIsNeverClaimedAgain() = runBlocking {
        val dao = db.smsDispatchDao()
        for (status in listOf(DispatchStatus.SENT, DispatchStatus.DELIVERED, DispatchStatus.SUPPRESSED, DispatchStatus.FAILED)) {
            val id = insertRow(status)
            assertEquals("$status must not be sent again", 0, dao.claimForSend(id, now))
        }
    }

    @Test
    fun aRowClaimedElsewhereNeitherBlocksNorCountsAsAFailure() {
        assertFalse(DispatchOrdering.blocksFollowing(AttemptOutcome.CLAIMED_ELSEWHERE))
        assertFalse(DispatchOrdering.blocksFollowing(AttemptOutcome.SUPPRESSED))
        assertTrue(DispatchOrdering.blocksFollowing(AttemptOutcome.RETRY_LATER))
    }
}
