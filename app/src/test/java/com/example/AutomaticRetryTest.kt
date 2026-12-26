package com.example

import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.DispatchStatus
import com.example.data.SmsDispatchEntity
import com.example.sms.RetryPolicy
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
 * A failed attempt must reach the destination on its own.
 *
 * Her report was "the message only arrives when I press repair". The cause was that a rejected send
 * went straight to FAILED, and the drain only takes PENDING and RETRY_SCHEDULED rows - so the repair
 * button, which resets the row, was the only thing that could ever move it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutomaticRetryTest {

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

    @Test
    fun aMomentaryRejectionIsRetriedAndAPermanentOneIsNot() {
        // The moment was wrong, not the message.
        assertTrue(RetryPolicy.isTransient("destination_unavailable"))
        assertTrue(RetryPolicy.isTransient("not_connected"))
        assertTrue(RetryPolicy.isTransient("api_ok_false"))
        assertTrue(RetryPolicy.isTransient("api_ok_false: bad request: message is too long"))
        assertTrue(RetryPolicy.isTransient("bad_request"))
        assertTrue(RetryPolicy.isTransient("unexpected_status_502"))
        assertTrue(RetryPolicy.isTransient("no_network"))

        // The message can never go there, so retrying only hides the reason.
        assertFalse(RetryPolicy.isTransient("chat_not_found"))
        assertFalse(RetryPolicy.isTransient("chat_migrated"))
        assertFalse(RetryPolicy.isTransient("bot_blocked"))
        assertFalse(RetryPolicy.isTransient("token_rejected"))
        assertFalse(RetryPolicy.isTransient("invalid_target_phone"))
        assertFalse(RetryPolicy.isTransient("empty_text"))
    }

    @Test
    fun aBookedRetryIsPickedUpByTheNextPassWithNoUserAction() = runBlocking {
        val dao = db.smsDispatchDao()
        val id = dao.insert(row(status = DispatchStatus.PENDING))

        // What the dispatcher does after a momentary rejection: book the next rung, do not fail.
        dao.scheduleRetry(
            id = id,
            status = DispatchStatus.RETRY_SCHEDULED,
            retryCount = 1,
            nextRetryAtMs = now + 30_000L,
            errorReason = "الوجهة لم تعد مفعلة أو تغيّرت. لم تُرسل الرسالة.",
            nowMs = now
        )

        assertTrue(
            "not due yet",
            dao.getActionableBatch(now + 1_000L).none { it.id == id }
        )
        val due = dao.getActionableBatch(now + 31_000L)
        assertTrue(
            "the retry comes back on its own, from the table, so a restart does not lose it",
            due.any { it.id == id }
        )
    }

    @Test
    fun aRowLeftFailedIsInvisibleToTheDrainWhichIsWhyRepairWasTheOnlyWay() = runBlocking {
        val dao = db.smsDispatchDao()
        val id = dao.insert(row(status = DispatchStatus.FAILED))
        assertTrue(dao.getActionableBatch(now + 60_000L).none { it.id == id })
        // The repair path still works, and it is still there - it is simply no longer the only way.
        dao.resetForManualRetry(id, now)
        assertTrue(dao.getActionableBatch(now + 1_000L).any { it.id == id })
    }

    private fun row(status: String) = SmsDispatchEntity(
        originalSender = "VF-Cash",
        matchedSection = "VF-Cash",
        messageBody = "تم إيداع 100 جنيه",
        targetPhone = "",
        subscriptionId = -1,
        dedupeHash = "h1",
        destinationId = "b1",
        destinationLabel = "بوت",
        channel = "TELEGRAM",
        status = status,
        createdAtMs = now,
        updatedAtMs = now
    )

    @Test
    fun aManualRetryKeepsTheReasonSoAFailedMessageAlwaysExplainsItself() = runBlocking {
        val dao = db.smsDispatchDao()
        val reason = "الوجهة لم تعد مفعلة أو تغيّرت. لم تُرسل الرسالة."
        val id = dao.insert(row(status = DispatchStatus.FAILED).copy(errorReason = reason))
        dao.resetForManualRetry(id, now)
        val after = dao.getById(id)
        assertEquals(DispatchStatus.PENDING, after?.status)
        assertEquals("the reason survives the repair", reason, after?.errorReason)
    }
}
