package com.example

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.AppDatabase
import com.example.data.DispatchStatus
import com.example.data.RetentionPolicy
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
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
        errorReason: String? = null
    ) = SmsDispatchEntity(
        originalSender = "VF-Cash",
        matchedSection = "VF-Cash",
        messageBody = "تم استلام 250 جنيه",
        targetPhone = "01012345678",
        subscriptionId = 1,
        dedupeHash = hash,
        channel = channel,
        status = status,
        nextRetryAtMs = nextRetryAtMs,
        errorReason = errorReason,
        createdAtMs = createdAtMs
    )

    @Test
    fun `a duplicate is judged per channel so both channels still deliver`() = runBlocking {
        val now = 1_000_000L
        dao.insert(row(hash = "h1", channel = DispatchChannelNames.SMS, createdAtMs = now))

        assertEquals(1, dao.countRecentWithHash("h1", DispatchChannelNames.SMS, now - 30_000L))
        assertEquals(0, dao.countRecentWithHash("h1", DispatchChannelNames.TELEGRAM, now - 30_000L))

        dao.insert(row(hash = "h1", channel = DispatchChannelNames.TELEGRAM, createdAtMs = now))
        assertEquals(1, dao.countRecentWithHash("h1", DispatchChannelNames.TELEGRAM, now - 30_000L))
        assertEquals(0, dao.countRecentWithHash("other", DispatchChannelNames.SMS, now - 30_000L))
    }

    @Test
    fun `a message older than the dedupe window is not a duplicate`() = runBlocking {
        val now = 1_000_000L
        dao.insert(row(hash = "h1", createdAtMs = now - 120_000L))

        assertEquals(0, dao.countRecentWithHash("h1", DispatchChannelNames.SMS, now - 30_000L))
        assertEquals(1, dao.countRecentWithHash("h1", DispatchChannelNames.SMS, now - 300_000L))
    }

    @Test
    fun `only rows that are due come back for sending`() = runBlocking {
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
        assertEquals(listOf("pending", "retry-due", "deferred-due"), batch.map { it.dedupeHash })
    }

    @Test
    fun `the pending counter covers deferred and retrying rows but not finished ones`() = runBlocking {
        dao.insert(row("pending"))
        dao.insert(row("deferred", status = DispatchStatus.DEFERRED, nextRetryAtMs = 2_000_000L))
        dao.insert(row("sent", status = DispatchStatus.SENT))
        dao.insert(row("failed", status = DispatchStatus.FAILED))

        assertEquals(2, dao.observePendingCount().first())
        assertEquals(1, dao.observeSuccessCount().first())
    }

    @Test
    fun `a manual retry puts the row back at the front of the queue with no error left`() = runBlocking {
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
    fun `a row whose carrier callback never arrived is found and then never resent`() = runBlocking {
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
    fun `old bodies are dropped while the delivery log keeps its metadata`() = runBlocking {
        val now = 100L * RetentionPolicy.DAY_MS
        val oldId = dao.insert(row("old", createdAtMs = now - 10L * RetentionPolicy.DAY_MS))
        val freshId = dao.insert(row("fresh", createdAtMs = now - 2L * RetentionPolicy.DAY_MS))

        val cutoff = RetentionPolicy.cutoffMs(now, 7)
        assertEquals(1, dao.pruneBodiesBefore(cutoff, RetentionPolicy.REDACTED_BODY, now))

        val old = dao.getById(oldId)
        val fresh = dao.getById(freshId)
        assertEquals(RetentionPolicy.REDACTED_BODY, old?.messageBody)
        assertEquals("تم استلام 250 جنيه", fresh?.messageBody)
        assertEquals("VF-Cash", old?.originalSender)
        assertEquals("VF-Cash", old?.matchedSection)
        assertEquals(DispatchStatus.PENDING, old?.status)
        assertTrue((old?.createdAtMs ?: 0L) < cutoff)

        assertEquals("pruning is idempotent", 0, dao.pruneBodiesBefore(cutoff, RetentionPolicy.REDACTED_BODY, now))
    }
}
