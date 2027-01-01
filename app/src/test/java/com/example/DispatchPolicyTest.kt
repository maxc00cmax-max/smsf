package com.example

import com.example.data.DispatchStatus
import com.example.data.SmsDispatchDao
import com.example.data.SmsDispatchEntity
import com.example.data.channel.DispatchChannelNames
import com.example.sms.SmsDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The queue policy that decides how often a message is retried and when it is given up on.
 * These numbers are what the shop lives with: too few retries loses a payment notice,
 * too many keeps a dead destination busy for hours.
 */
class DispatchPolicyTest {

    private data class RetryCall(
        val id: Long,
        val status: String,
        val retryCount: Int,
        val nextRetryAtMs: Long,
        val errorReason: String?,
        val nowMs: Long
    )

    private data class StatusUpdate(val id: Long, val status: String, val errorReason: String?)

    private class FakeDispatchDao : SmsDispatchDao {
        val retries = mutableListOf<RetryCall>()
        val statusUpdates = mutableListOf<StatusUpdate>()

        override fun observeRecentDispatches(): Flow<List<SmsDispatchEntity>> = flowOf(emptyList())
        override fun observeSuccessCount(): Flow<Int> = flowOf(0)
        override fun observePendingCount(): Flow<Int> = flowOf(0)
        override suspend fun getActionableBatch(nowMs: Long): List<SmsDispatchEntity> = emptyList()
        override suspend fun getById(id: Long): SmsDispatchEntity? = null
        override suspend fun heldRows(): List<com.example.data.SmsDispatchEntity> = emptyList()
        override suspend fun countDeliveredSameBody(
            destinationId: String,
            body: String,
            sender: String,
            id: Long,
            sinceMs: Long
        ): Int = 0

        override suspend fun countRecentWithHash(hash: String, channel: String, sinceMs: Long): Int = 0
        override suspend fun insert(entity: SmsDispatchEntity): Long = 1L

        override suspend fun oldestQueued(limit: Int): List<SmsDispatchEntity> = emptyList()

        override suspend fun claimForSend(id: Long, nowMs: Long): Int = 0

        override suspend fun updateStatus(id: Long, status: String, errorReason: String?, nowMs: Long) {
            statusUpdates += StatusUpdate(id, status, errorReason)
        }

        override suspend fun scheduleRetry(
            id: Long,
            status: String,
            retryCount: Int,
            nextRetryAtMs: Long,
            errorReason: String?,
            nowMs: Long
        ) {
            retries += RetryCall(id, status, retryCount, nextRetryAtMs, errorReason, nowMs)
        }

        override suspend fun failUnsentForDestination(destinationId: String, reason: String, now: Long): Int = 0
        override suspend fun reassignUnsentDestination(oldDestinationId: String, newDestinationId: String, newDestinationLabel: String, now: Long): Int = 0
        override suspend fun markSendingUnconfirmed(id: Long, staleBeforeMs: Long, reason: String, nowMs: Long): Int = 0
        override suspend fun getStaleSending(staleBeforeMs: Long): List<SmsDispatchEntity> = emptyList()
        override suspend fun pruneBodiesBefore(cutoffMs: Long, placeholder: String, nowMs: Long): Int = 0
        override suspend fun deferUntil(id: Long, status: String, nextRetryAtMs: Long, errorReason: String?, nowMs: Long) = Unit
        override suspend fun wakeDeferredForNetwork(nowMs: Long): Int = 0
        override suspend fun resetForManualRetry(id: Long, nowMs: Long) = Unit
        override suspend fun bindHeldRowForRetry(
            id: Long,
            destinationId: String,
            destinationLabel: String,
            channel: String,
            targetPhone: String,
            sendSubscriptionId: Int,
            nowMs: Long
        ): Int = 0
        override suspend fun deleteTerminalBefore(cutoffMs: Long): Int = 0
        override suspend fun clearAll() = Unit

        override suspend fun countQueued(): Int = 0

        override suspend fun countDeliveredNow(): Int = 0

        override suspend fun countDropped(): Int = 0

        override suspend fun requeueDropped(nowMs: Long): Int = 0

        override suspend fun oldestQueuedIds(limit: Int): List<Long> = emptyList()

        override suspend fun dropQueued(ids: List<Long>, reason: String, nowMs: Long): Int = 0
    }

    private fun dispatch(retryCount: Int) = SmsDispatchEntity(
        id = 7,
        originalSender = "VF-Cash",
        matchedSection = "VF-Cash",
        messageBody = "تم استلام 250 جنيه",
        targetPhone = "01012345678",
        subscriptionId = 1,
        dedupeHash = "hash-1",
        channel = DispatchChannelNames.TELEGRAM,
        retryCount = retryCount
    )

    @Test
    fun `a first failure waits thirty seconds and keeps the reason`() {
        val dao = FakeDispatchDao()
        runBlocking { SmsDispatcher.scheduleRetryOrFail(dao, dispatch(retryCount = 0), "تليجرام لا يستجيب") }

        assertEquals(1, dao.retries.size)
        val call = dao.retries.single()
        assertEquals(7L, call.id)
        assertEquals(DispatchStatus.RETRY_SCHEDULED, call.status)
        assertEquals(1, call.retryCount)
        assertEquals(30_000L, call.nextRetryAtMs - call.nowMs)
        assertEquals("تليجرام لا يستجيب", call.errorReason)
        assertTrue(dao.statusUpdates.isEmpty())
    }

    @Test
    fun `the retry ladder backs off and the fifth failure gives up`() {
        val expectedDelays = listOf(30_000L, 120_000L, 300_000L, 600_000L)
        expectedDelays.forEachIndexed { attempt, expectedDelay ->
            val dao = FakeDispatchDao()
            runBlocking { SmsDispatcher.scheduleRetryOrFail(dao, dispatch(retryCount = attempt), "فشل الإرسال") }
            val call = dao.retries.single()
            assertEquals("attempt ${attempt + 1}", attempt + 1, call.retryCount)
            assertEquals("attempt ${attempt + 1}", expectedDelay, call.nextRetryAtMs - call.nowMs)
        }

        val exhausted = FakeDispatchDao()
        runBlocking { SmsDispatcher.scheduleRetryOrFail(exhausted, dispatch(retryCount = 4), "فشل الإرسال") }
        assertTrue(exhausted.retries.isEmpty())
        assertEquals(DispatchStatus.FAILED, exhausted.statusUpdates.single().status)
        assertEquals("فشل الإرسال", exhausted.statusUpdates.single().errorReason)
    }

    @Test
    fun `the retry helper reports when the ladder is exhausted`() {
        val retrying = FakeDispatchDao()
        val stillRetrying = runBlocking {
            SmsDispatcher.scheduleRetryOrFail(retrying, dispatch(retryCount = 0), "فشل الإرسال")
        }
        assertFalse("a booked retry is not terminal", stillRetrying)

        val exhausted = FakeDispatchDao()
        val gaveUp = runBlocking {
            SmsDispatcher.scheduleRetryOrFail(exhausted, dispatch(retryCount = 4), "فشل الإرسال")
        }
        assertTrue("the fifth failure is terminal", gaveUp)
    }

    @Test
    fun `a deferred retry never waits less than thirty seconds`() {
        val now = 1_000_000L
        val next = SmsDispatcher.nextDeferAtMs(createdAtMs = now - 60_000L, delayMs = 1_000L, nowMs = now)
        assertNotNull(next)
        assertEquals(now + 30_000L, next)
    }

    @Test
    fun `a deferred retry never overshoots the twenty four hour horizon`() {
        val createdAt = 5_000_000L
        val horizon = createdAt + 24L * 60L * 60L * 1000L
        val now = horizon - 60_000L
        assertEquals(horizon, SmsDispatcher.nextDeferAtMs(createdAt, delayMs = 3_600_000L, nowMs = now))
    }

    @Test
    fun `once the horizon has passed the message fails instead of waiting again`() {
        val createdAt = 5_000_000L
        val horizon = createdAt + 24L * 60L * 60L * 1000L
        assertNull(SmsDispatcher.nextDeferAtMs(createdAt, delayMs = 60_000L, nowMs = horizon))
        assertNull(SmsDispatcher.nextDeferAtMs(createdAt, delayMs = 60_000L, nowMs = horizon + 1))
    }

    @Test
    fun `every telegram failure reason has its own arabic sentence`() {
        val reasons = listOf(
            "not_connected", "token_rejected", "bot_blocked", "bot_not_in_chat",
            "chat_not_found", "no_network", "telegram_unavailable", "rate_limited",
            "partial_delivery", "empty_text"
        )
        val messages = reasons.map { SmsDispatcher.reasonArabic(DispatchChannelNames.TELEGRAM, it) }
        messages.forEach { assertTrue("empty message for a known reason", it.isNotBlank()) }
        assertEquals("each reason needs its own sentence", reasons.size, messages.toSet().size)
        assertTrue(messages.none { it.contains("token_rejected") })
    }

    @Test
    fun `an unknown telegram reason still names the code for support`() {
        val message = SmsDispatcher.reasonArabic(DispatchChannelNames.TELEGRAM, "unexpected_status_418")
        assertTrue(message.contains("unexpected_status_418"))
    }

    @Test
    fun `sms failures are passed through untouched`() {
        assertEquals("فشل الإرسال", SmsDispatcher.reasonArabic(DispatchChannelNames.SMS, "فشل الإرسال"))
        assertEquals("rate_limited", SmsDispatcher.reasonArabic(DispatchChannelNames.SMS, "rate_limited"))
    }
}
