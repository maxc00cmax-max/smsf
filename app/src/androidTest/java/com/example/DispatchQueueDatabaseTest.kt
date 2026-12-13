package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.AppDatabase
import com.example.data.DispatchStatus
import com.example.data.RetentionPolicy
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import com.example.data.SmsPartReceipt
import com.example.data.channel.DispatchChannelNames
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The queue table itself: what counts as a duplicate, which rows are ready to send, and what
 * happens to a body once the retention window has passed.
 *
 * These are SQL rules, so they are checked against a real in-memory database on a device or
 * emulator: `./gradlew connectedDebugAndroidTest`. CI runs them in the
 * "android instrumented tests (emulator)" job, which is part of ci-required.
 *
 * Method names are plain camelCase on purpose: the instrumented test classes are dexed for the
 * app's minSdk, and D8 refuses a class name with spaces in it, which is what a backticked test
 * name compiles to.
 */
@RunWith(AndroidJUnit4::class)
class DispatchQueueDatabaseTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: SmsDispatchDao

    @Before
    fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.smsDispatchDao()
    }

    @After
    fun closeDatabase() {
        db.close()
    }

    private fun row(
        hash: String,
        channel: String = DispatchChannelNames.SMS,
        createdAtMs: Long = 1_000_000L,
        status: String = DispatchStatus.PENDING,
        nextRetryAtMs: Long = 0L,
        errorReason: String? = null,
        destinationId: String = channel
    ) = SmsDispatchEntity(
        originalSender = "VF-Cash",
        matchedSection = "VF-Cash",
        messageBody = "تم استلام 250 جنيه",
        targetPhone = "01012345678",
        subscriptionId = 1,
        dedupeHash = hash,
        destinationId = destinationId,
        destinationLabel = destinationId,
        channel = channel,
        status = status,
        nextRetryAtMs = nextRetryAtMs,
        errorReason = errorReason,
        createdAtMs = createdAtMs
    )

    @Test
    fun aDuplicateIsJudgedPerDestinationSoEveryDestinationStillDelivers() = runBlocking {
        val now = 1_000_000L
        dao.insert(row(hash = "h1", channel = DispatchChannelNames.SMS, createdAtMs = now))

        assertEquals(1, dao.countRecentWithHash("h1", DispatchChannelNames.SMS, now - 30_000L))
        assertEquals(0, dao.countRecentWithHash("h1", DispatchChannelNames.TELEGRAM, now - 30_000L))

        dao.insert(row(hash = "h1", channel = DispatchChannelNames.TELEGRAM, createdAtMs = now))
        assertEquals(1, dao.countRecentWithHash("h1", DispatchChannelNames.TELEGRAM, now - 30_000L))
        assertEquals(0, dao.countRecentWithHash("other", DispatchChannelNames.SMS, now - 30_000L))
    }

    @Test
    fun aMessageOlderThanTheDedupeWindowIsNotADuplicate() = runBlocking {
        val now = 1_000_000L
        dao.insert(row(hash = "h1", createdAtMs = now - 120_000L))

        assertEquals(0, dao.countRecentWithHash("h1", DispatchChannelNames.SMS, now - 30_000L))
        assertEquals(1, dao.countRecentWithHash("h1", DispatchChannelNames.SMS, now - 300_000L))
    }

    @Test
    fun onlyRowsThatAreDueComeBackForSending() = runBlocking {
        val now = 1_000_000L
        dao.insert(row("pending", createdAtMs = now - 5_000L))
        dao.insert(
            row("retry-due", createdAtMs = now - 4_000L, status = DispatchStatus.RETRY_SCHEDULED, nextRetryAtMs = now - 1_000L)
        )
        dao.insert(
            row("retry-later", createdAtMs = now - 3_000L, status = DispatchStatus.RETRY_SCHEDULED, nextRetryAtMs = now + 60_000L)
        )
        dao.insert(
            row("deferred-due", createdAtMs = now - 2_000L, status = DispatchStatus.DEFERRED, nextRetryAtMs = now - 500L)
        )
        dao.insert(row("sent", createdAtMs = now - 1_000L, status = DispatchStatus.SENT))
        dao.insert(row("failed", createdAtMs = now - 900L, status = DispatchStatus.FAILED))

        val batch = dao.getActionableBatch(now)
        assertEquals(listOf("pending"), batch.map { it.dedupeHash })
        dao.updateStatus(batch.single().id, DispatchStatus.SENT, null, now)
        val retry = dao.getActionableBatch(now).single()
        assertEquals("retry-due", retry.dedupeHash)
        dao.updateStatus(retry.id, DispatchStatus.SENT, null, now)
        assertTrue(dao.getActionableBatch(now).isEmpty())
        dao.insert(row("independent", createdAtMs = now, destinationId = "other"))
        assertEquals(listOf("independent"), dao.getActionableBatch(now).map { it.dedupeHash })
    }

    @Test
    fun thePendingCounterCoversDeferredAndRetryingRowsButNotFinishedOnes() = runBlocking {
        dao.insert(row("pending"))
        dao.insert(row("deferred", status = DispatchStatus.DEFERRED, nextRetryAtMs = 2_000_000L))
        dao.insert(row("sent", status = DispatchStatus.SENT))
        dao.insert(row("failed", status = DispatchStatus.FAILED))

        assertEquals(2, dao.observePendingCount().first())
        assertEquals(1, dao.observeSuccessCount().first())
    }

    @Test
    fun aManualRetryPutsTheRowBackAtTheFrontOfTheQueueWithNoErrorLeft() = runBlocking {
        val id = dao.insert(
            row("failed", status = DispatchStatus.FAILED, nextRetryAtMs = 9_000L, errorReason = "تعذر الإرسال")
        )
        dao.resetForManualRetry(id, nowMs = 2_000_000L)

        val reloaded = dao.getById(id)
        assertEquals(DispatchStatus.PENDING, reloaded?.status)
        assertEquals(0L, reloaded?.nextRetryAtMs)
        assertNull(reloaded?.errorReason)
        assertEquals(listOf("failed"), dao.getActionableBatch(2_000_000L).map { it.dedupeHash })
    }

    @Test
    fun aRowWhoseCarrierCallbackNeverArrivedIsFoundAndThenNeverResent() = runBlocking {
        val now = 1_000_000L
        val id = dao.insert(
            row("lost-callback", createdAtMs = now - 60_000L, status = DispatchStatus.SENDING)
        )
        // updatedAtMs defaults to the wall clock, so the row is fresh and must not be touched yet.
        assertTrue(dao.getStaleSending(now - 300_000L).none { it.id == id })

        dao.updateStatus(id, DispatchStatus.SENDING, null, now - 400_000L)
        val stale = dao.getStaleSending(now - 300_000L)
        assertEquals(listOf("lost-callback"), stale.map { it.dedupeHash })

        dao.updateStatus(id, DispatchStatus.SENT_UNCONFIRMED, "لم يصل تأكيد الشبكة", now)
        assertTrue(
            "an unconfirmed row must never come back for sending",
            dao.getActionableBatch(now + 86_400_000L).none { it.dedupeHash == "lost-callback" }
        )
        assertEquals(0, dao.observePendingCount().first())
        assertEquals(0, dao.observeSuccessCount().first())
    }

    @Test
    fun oldBodiesAreDroppedWhileTheDeliveryLogKeepsItsMetadata() = runBlocking {
        val now = 100L * RetentionPolicy.DAY_MS
        val oldId = dao.insert(row("old", status = DispatchStatus.DELIVERED, createdAtMs = now - 10L * RetentionPolicy.DAY_MS))
        val freshId = dao.insert(row("fresh", createdAtMs = now - 2L * RetentionPolicy.DAY_MS))

        val cutoff = RetentionPolicy.cutoffMs(now, 7)
        assertEquals(1, dao.pruneBodiesBefore(cutoff, RetentionPolicy.REDACTED_BODY, now))

        val old = dao.getById(oldId)
        val fresh = dao.getById(freshId)
        assertEquals(RetentionPolicy.REDACTED_BODY, old?.messageBody)
        assertEquals("تم استلام 250 جنيه", fresh?.messageBody)
        assertEquals("VF-Cash", old?.originalSender)
        assertEquals("VF-Cash", old?.matchedSection)
        assertEquals(DispatchStatus.DELIVERED, old?.status)
        assertTrue((old?.createdAtMs ?: 0L) < cutoff)

        assertEquals("pruning is idempotent", 0, dao.pruneBodiesBefore(cutoff, RetentionPolicy.REDACTED_BODY, now))
    }

    @Test
    fun retentionNeverClearsABodyThatHasNotBeenDelivered() = runBlocking {
        // The rule: delivery state first, age second. A message the shop never received keeps its
        // text however old it is, because that text is the money notification itself. Only a
        // delivered row ages out.
        val now = 100L * RetentionPolicy.DAY_MS
        val old = now - 30L * RetentionPolicy.DAY_MS
        val deliveredId = dao.insert(row("ret-delivered", status = DispatchStatus.DELIVERED, createdAtMs = old))
        val pendingId = dao.insert(row("ret-pending", status = DispatchStatus.PENDING, createdAtMs = old))
        val failedId = dao.insert(row("ret-failed", status = DispatchStatus.FAILED, createdAtMs = old))

        val cutoff = RetentionPolicy.cutoffMs(now, 7)
        assertEquals("only the delivered row is redacted", 1, dao.pruneBodiesBefore(cutoff, RetentionPolicy.REDACTED_BODY, now))

        assertEquals(RetentionPolicy.REDACTED_BODY, dao.getById(deliveredId)?.messageBody)
        assertEquals("still owed, still readable", "تم استلام 250 جنيه", dao.getById(pendingId)?.messageBody)
        assertEquals("a failed send is still owed", "تم استلام 250 جنيه", dao.getById(failedId)?.messageBody)

        assertEquals("only the delivered row is removed", 1, dao.deleteTerminalBefore(cutoff))
        assertNull("the delivered row is gone", dao.getById(deliveredId))
        assertEquals("the pending row stays", DispatchStatus.PENDING, dao.getById(pendingId)?.status)
        assertEquals("the failed row stays, with its text", "تم استلام 250 جنيه", dao.getById(failedId)?.messageBody)
    }

    @Test
    fun whatTheCeilingTookOutIsCountedAndCanBePutBack() = runBlocking {
        // Nothing is lost to volume without a trace: a row the ceiling dropped is counted for the
        // dashboard, and the button puts every one of them back in the queue.
        val now = 3_000_000L
        dao.insert(row("kept", status = DispatchStatus.DROPPED, createdAtMs = now - 3_000L, errorReason = "الطابور وصل حده الأقصى"))
        dao.insert(row("kept2", status = DispatchStatus.DROPPED, createdAtMs = now - 2_000L, errorReason = "الطابور وصل حده الأقصى"))
        dao.insert(row("kept3", status = DispatchStatus.DROPPED, createdAtMs = now - 1_000L, errorReason = "الطابور وصل حده الأقصى"))
        dao.insert(row("already-sent", status = DispatchStatus.SENT, createdAtMs = now - 500L))

        assertEquals("three are owed", 3, dao.countDropped())
        assertEquals("and they are not counted as queued", 0, dao.countQueued())

        assertEquals("the button requeues all three", 3, dao.requeueDropped(now))
        assertEquals("nothing is owed any more", 0, dao.countDropped())
        assertEquals("and they are back in the queue", 3, dao.countQueued())

        val requeued = dao.getActionableBatch(nowMs = now + 1_000L).single()
        assertEquals("the oldest goes first", "kept", requeued.dedupeHash)
        assertEquals("with no leftover reason", null, requeued.errorReason)
    }

    @Test
    fun multipartReceiptsAreUniquePerPartAndAttempt() = runBlocking {
        val id = dao.insert(row("multipart", status = DispatchStatus.SENDING))
        val receipts = db.smsPartReceiptDao()
        val lastPart = SmsPartReceipt(id, 1, "sent", 2)
        receipts.record(lastPart)
        receipts.record(lastPart)
        receipts.record(lastPart.copy(attempt = 0, partIndex = 1))
        receipts.record(lastPart.copy(kind = "delivered"))
        assertEquals(1, receipts.count(id, 1, "sent"))
        receipts.record(lastPart.copy(partIndex = 0))
        receipts.record(lastPart.copy(partIndex = 1))
        assertEquals(3, receipts.count(id, 1, "sent"))
        assertEquals(1, receipts.count(id, 1, "delivered"))
    }

    @Test
    fun staleRecoveryDoesNotOverwriteAnAcceptedMessage() = runBlocking {
        val id = dao.insert(row("accepted", status = DispatchStatus.SENDING))
        dao.updateStatus(id, DispatchStatus.SENT, null, 100)
        assertEquals(0, dao.markSendingUnconfirmed(id, Long.MAX_VALUE, "uncertain", 200))
        assertEquals(DispatchStatus.SENT, dao.getById(id)?.status)
    }

    @Test
    fun removingADestinationFailsItsQueuedRowsWithoutTouchingOtherDestinations() = runBlocking {
        val queued = dao.insert(row("a", destinationId = "tg-a"))
        val accepted = dao.insert(row("a-sent", destinationId = "tg-a", status = DispatchStatus.SENT))
        val other = dao.insert(row("b", destinationId = "tg-b"))
        assertEquals(1, dao.failUnsentForDestination("tg-a", "وجهة محذوفة", 2_000_000L))
        assertEquals(DispatchStatus.FAILED, dao.getById(queued)?.status)
        assertEquals("وجهة محذوفة", dao.getById(queued)?.errorReason)
        assertEquals(DispatchStatus.SENT, dao.getById(accepted)?.status)
        assertEquals(listOf(other), dao.getActionableBatch(2_000_000L).map { it.id })
    }

    @Test
    fun aBurstIsDrainedInArrivalOrderAndOnlyOneMessagePerDestinationIsInFlight() {
        // Round two of her audit: if a lot of messages arrive at once, does the app order them or
        // choke? The drain answers both halves: the oldest goes first, and only one message per
        // destination is ever in flight, so a slow send cannot overtake an older one.
        runBlocking {
            val base = 1_000_000L
            // Inserted newest first on purpose: arrival order is the timestamp, not the insert order.
            (40 downTo 1).forEach { n ->
                dao.insert(row(hash = "burst-$n", createdAtMs = base + n * 1_000L))
            }

            val first = dao.getActionableBatch(nowMs = base + 100_000L)
            assertEquals("one message per destination in flight", 1, first.size)
            assertEquals("the oldest message goes first", "burst-1", first.single().dedupeHash)

            // The next one does not overtake it: while the oldest is still owed, the drain offers the
            // same message again and never a newer one.
            val second = dao.getActionableBatch(nowMs = base + 100_000L)
            assertEquals("the head of the queue stays the head", 1, second.size)
            assertEquals("and it is the same message", "burst-1", second.single().dedupeHash)
        }
    }

    @Test
    fun aBurstOfSixHundredAndTwentyAllReachesTheDestinationInOrder() {
        // Her question, answered the way the shop experiences it: after a 620 message burst, every
        // one of them reaches the destination, in arrival order, and nothing is dropped. Volume is
        // answered by storage and a paced drain, not by discarding money messages.
        runBlocking {
            val base = 2_000_000L
            (1..620).forEach { n ->
                dao.insert(row(hash = "burst-$n", createdAtMs = base + n * 1_000L))
            }
            assertEquals("every message is queued", 620, dao.countQueued())

            val delivered = mutableListOf<String>()
            var guard = 0
            while (guard++ < 2_000) {
                val batch = dao.getActionableBatch(nowMs = base + 900_000L)
                if (batch.isEmpty()) break
                batch.forEach {
                    delivered += it.dedupeHash
                    dao.updateStatus(it.id, DispatchStatus.SENT, null, base + 900_000L)
                }
            }

            assertEquals("all 620 reach the destination", 620, delivered.size)
            assertEquals("none is dropped", 0, dao.countQueued())
            assertEquals(
                "and in arrival order",
                (1..620).map { "burst-$it" },
                delivered
            )
            val droppedRows = (1L..620L).mapNotNull { dao.getById(it) }
                .count { it.status == DispatchStatus.DROPPED }
            assertEquals("nothing was discarded for volume", 0, droppedRows)
        }
    }
}
