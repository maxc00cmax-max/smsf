package com.example

import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.DispatchStatus
import com.example.data.RetentionPolicy
import com.example.data.SmsDispatchEntity
import com.example.data.channel.DispatchChannelNames
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The queue has to outlive the process and stay bounded.
 *
 * A shop phone runs for months. If a queued message dies with the process, a payment notice is
 * lost; if the table only ever grows, the delivery log and the dedupe history grow with it until
 * the phone is out of space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmsQueueReliabilityTest {

    private val context = RuntimeEnvironment.getApplication()
    private var open: AppDatabase? = null

    @After
    fun closeDatabase() {
        open?.close()
    }

    private fun database(name: String): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*AppDatabase.migrations)
            .allowMainThreadQueries()
            .build()
            .also { open = it }

    private fun row(
        hash: String,
        status: String = DispatchStatus.PENDING,
        createdAtMs: Long,
        sendSubscriptionId: Int = -1
    ) = SmsDispatchEntity(
        originalSender = "VF-Cash",
        matchedSection = "VF-Cash",
        messageBody = "تم استلام 250 جنيه",
        targetPhone = "01012345678",
        subscriptionId = 2,
        sendSubscriptionId = sendSubscriptionId,
        dedupeHash = hash,
        channel = DispatchChannelNames.SMS,
        destinationId = "sms",
        status = status,
        createdAtMs = createdAtMs,
        updatedAtMs = createdAtMs
    )

    @Test
    fun aQueuedMessageSurvivesTheProcessBeingKilled() = runBlocking {
        val name = "queue-survives.db"
        val now = 1_700_000_000_000L

        val first = database(name)
        val id = first.smsDispatchDao().insert(row("survives", createdAtMs = now, sendSubscriptionId = 4))
        first.close()

        // A new process: same file, brand new Room instance.
        val second = database(name)
        val restored = second.smsDispatchDao().getById(id)

        assertNotNull("a queued message must still be queued after a restart", restored)
        assertEquals(DispatchStatus.PENDING, restored?.status)
        assertEquals("تم استلام 250 جنيه", restored?.messageBody)
        assertEquals("the chosen sending SIM survives too", 4, restored?.sendSubscriptionId)
        assertEquals(1, second.smsDispatchDao().observePendingCount().first())
    }

    @Test
    fun onlyDeliveredRowsAgeOutWhileAnythingStillOwedStays() = runBlocking {
        val db = database("queue-prune.db")
        val dao = db.smsDispatchDao()
        val now = 100L * RetentionPolicy.DAY_MS
        val old = now - 10L * RetentionPolicy.DAY_MS
        val cutoff = RetentionPolicy.cutoffMs(now, RetentionPolicy.DEFAULT_RETENTION_DAYS)

        val oldDelivered = dao.insert(row("old-delivered", DispatchStatus.DELIVERED, createdAtMs = old))
        val oldFailed = dao.insert(row("old-failed", DispatchStatus.FAILED, createdAtMs = old))
        val oldPending = dao.insert(row("old-pending", DispatchStatus.PENDING, createdAtMs = old))
        val freshDelivered = dao.insert(row("fresh-delivered", DispatchStatus.DELIVERED, createdAtMs = now))

        val deleted = dao.deleteTerminalBefore(cutoff)

        // Delivery state first, age second: a failed send is a message the shop never received, so
        // it keeps its row and its text however old it is. Only what reached the destination ages out.
        assertEquals(1, deleted)
        assertEquals(null, dao.getById(oldDelivered))
        assertNotNull("a failed send is still owed, so it stays", dao.getById(oldFailed))
        assertEquals("تم استلام 250 جنيه", dao.getById(oldFailed)?.messageBody)
        assertNotNull("a message still waiting is never pruned", dao.getById(oldPending))
        assertNotNull("recent history is kept", dao.getById(freshDelivered))
    }

    @Test
    fun theDedupeHistoryIsPrunedWithTheRows() = runBlocking {
        val db = database("queue-dedupe.db")
        val dao = db.smsDispatchDao()
        val now = 100L * RetentionPolicy.DAY_MS
        val cutoff = RetentionPolicy.cutoffMs(now, RetentionPolicy.DEFAULT_RETENTION_DAYS)

        dao.insert(row("ancient", DispatchStatus.DELIVERED, createdAtMs = now - 40L * RetentionPolicy.DAY_MS))
        assertEquals(1, dao.countRecentWithHash("ancient", "sms", sinceMs = 0L))

        dao.deleteTerminalBefore(cutoff)

        assertEquals(
            "a pruned row must not keep blocking a message that arrives again",
            0,
            dao.countRecentWithHash("ancient", "sms", sinceMs = 0L)
        )
    }

    @Test
    fun anUnconfirmedSendNeverComesBackToTheQueue() = runBlocking {
        val db = database("queue-unconfirmed.db")
        val dao = db.smsDispatchDao()
        val now = 1_700_000_000_000L

        dao.insert(row("lost-callback", DispatchStatus.SENT_UNCONFIRMED, createdAtMs = now))

        val actionable = dao.getActionableBatch(now + 24L * 60L * 60L * 1000L)
        assertTrue("a message the carrier took must never be resent", actionable.isEmpty())
    }

    @Test
    fun returningInternetWakesOnlyDeferredRowsAndNeverTouchesUnconfirmedOrSending() = runBlocking {
        val db = database("queue-network-wake.db")
        val dao = db.smsDispatchDao()
        val now = 1_700_000_000_000L

        val deferredId = dao.insert(row("offline-tg", DispatchStatus.DEFERRED, createdAtMs = now))
        dao.deferUntil(deferredId, DispatchStatus.DEFERRED, now + 60_000L, "لا يوجد إنترنت", now)

        val retryId = dao.insert(row("retry-sms", DispatchStatus.RETRY_SCHEDULED, createdAtMs = now))
        dao.scheduleRetry(retryId, DispatchStatus.RETRY_SCHEDULED, 1, now + 120_000L, "فشل", now)

        val unconfirmedId = dao.insert(row("unconfirmed", DispatchStatus.SENT_UNCONFIRMED, createdAtMs = now))
        val sendingId = dao.insert(row("sending", DispatchStatus.SENDING, createdAtMs = now))

        val woken = dao.wakeDeferredForNetwork(now + 2_000L)
        assertEquals(1, woken)

        assertEquals(0L, dao.getById(deferredId)?.nextRetryAtMs)
        assertEquals(DispatchStatus.DEFERRED, dao.getById(deferredId)?.status)
        assertEquals(now + 120_000L, dao.getById(retryId)?.nextRetryAtMs)
        assertEquals(DispatchStatus.SENT_UNCONFIRMED, dao.getById(unconfirmedId)?.status)
        assertEquals(DispatchStatus.SENDING, dao.getById(sendingId)?.status)

        val actionable = dao.getActionableBatch(now + 2_000L)
        assertEquals(listOf(deferredId), actionable.map { it.id })
    }
}
