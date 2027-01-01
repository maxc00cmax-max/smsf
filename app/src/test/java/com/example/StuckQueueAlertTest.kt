package com.example

import com.example.sms.StuckQueueAlert
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round four of the audit: nothing is held silently.
 *
 * A message waiting for the network, refused by the bot, or blocked by a permission must produce one
 * short message to her with the count and the reason - and the alarm itself must not become noise.
 */
class StuckQueueAlertTest {

    private val now = 1_700_000_000_000L

    @Test
    fun anEmptyQueueNeverReports() {
        assertFalse(StuckQueueAlert.shouldReport(0, 60L * 60L * 1000L, now, 0L))
    }

    @Test
    fun aQueueThatHasOnlyJustStartedWaitingIsLeftAlone() {
        assertFalse(StuckQueueAlert.shouldReport(2, StuckQueueAlert.STUCK_AFTER_MS - 1L, now, 0L))
    }

    @Test
    fun aQueueThatIsStillHeldIsReportedOnce() {
        assertTrue(StuckQueueAlert.shouldReport(2, StuckQueueAlert.STUCK_AFTER_MS, now, 0L))
        // Reported a minute ago: stay quiet.
        assertFalse(StuckQueueAlert.shouldReport(2, StuckQueueAlert.STUCK_AFTER_MS, now, now - 60_000L))
        // An hour later, and still stuck: say it again.
        assertTrue(
            StuckQueueAlert.shouldReport(
                2,
                StuckQueueAlert.STUCK_AFTER_MS,
                now,
                now - StuckQueueAlert.REPORT_GAP_MS
            )
        )
    }

    @Test
    fun aClockThatJumpsBackwardsDoesNotSilenceTheReport() {
        assertTrue(StuckQueueAlert.shouldReport(1, StuckQueueAlert.STUCK_AFTER_MS, now, now + 60_000L))
    }

    @Test
    fun theReportNamesTheCountTheReasonAndTheWaitWithoutAnyMessageText() {
        val text = StuckQueueAlert.Report(
            count = 3,
            reasonArabic = "لا يوجد إنترنت لإرسال رسالة تليجرام، ستُعاد المحاولة تلقائياً",
            oldestAgeMs = 12L * 60L * 1000L
        ).textArabic()
        assertTrue(text.contains("3"))
        assertTrue(text.contains("إنترنت"))
        assertTrue(text.contains("12"))
        assertTrue("no message body can reach this text", !text.contains("جنيه"))
    }

    @Test
    fun aHeldRowAlwaysCarriesAReasonEvenBeforeItsFirstAttempt() = kotlinx.coroutines.runBlocking {
        // A row that was written but never attempted has no error text yet. That used to leave the
        // reason empty, so the alert said "1 رسالة معلقة" with no cause at all.
        val dao = object : com.example.data.SmsDispatchDao {
            override fun observeRecentDispatches() = kotlinx.coroutines.flow.flowOf(emptyList<com.example.data.SmsDispatchEntity>())
            override fun observeSuccessCount() = kotlinx.coroutines.flow.flowOf(0)
            override fun observePendingCount() = kotlinx.coroutines.flow.flowOf(1)
            override suspend fun getActionableBatch(nowMs: Long) = emptyList<com.example.data.SmsDispatchEntity>()
            override suspend fun getById(id: Long) = null
            override suspend fun heldRows(): List<com.example.data.SmsDispatchEntity> = emptyList()
            override suspend fun countRecentWithHash(hash: String, destinationId: String, sinceMs: Long) = 0
            override suspend fun countDeliveredSameBody(destinationId: String, body: String, sender: String, id: Long, sinceMs: Long) = 0
            override suspend fun insert(entity: com.example.data.SmsDispatchEntity) = 0L
            override suspend fun claimForSend(id: Long, nowMs: Long) = 0
            override suspend fun updateStatus(id: Long, status: String, errorReason: String?, nowMs: Long) = Unit
            override suspend fun scheduleRetry(id: Long, status: String, retryCount: Int, nextRetryAtMs: Long, errorReason: String?, nowMs: Long) = Unit
            override suspend fun failUnsentForDestination(destinationId: String, reason: String, now: Long) = 0
            override suspend fun reassignUnsentDestination(oldDestinationId: String, newDestinationId: String, newDestinationLabel: String, now: Long) = 0
            override suspend fun markSendingUnconfirmed(id: Long, staleBeforeMs: Long, reason: String, nowMs: Long) = 0
            override suspend fun getStaleSending(staleBeforeMs: Long) = emptyList<com.example.data.SmsDispatchEntity>()
            override suspend fun pruneBodiesBefore(cutoffMs: Long, placeholder: String, nowMs: Long) = 0
            override suspend fun deleteTerminalBefore(cutoffMs: Long) = 0
            override suspend fun deferUntil(id: Long, status: String, nextRetryAtMs: Long, errorReason: String?, nowMs: Long) = Unit
            override suspend fun wakeDeferredForNetwork(nowMs: Long) = 0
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
            override suspend fun clearAll() = Unit
            override suspend fun countQueued() = 1
            override suspend fun oldestQueued(limit: Int) = listOf(
                com.example.data.SmsDispatchEntity(
                    id = 1,
                    originalSender = "VF-Cash",
                    matchedSection = "VF-Cash",
                    messageBody = "تم إيداع",
                    targetPhone = "",
                    subscriptionId = -1,
                    dedupeHash = "h",
                    destinationId = "b1",
                    destinationLabel = "بوت",
                    channel = "TELEGRAM",
                    status = com.example.data.DispatchStatus.PENDING,
                    errorReason = null,
                    createdAtMs = 0L,
                    updatedAtMs = 0L
                )
            )
            override suspend fun countDeliveredNow() = 0
            override suspend fun countDropped() = 0
            override suspend fun requeueDropped(nowMs: Long) = 0
            override suspend fun oldestQueuedIds(limit: Int) = emptyList<Long>()
            override suspend fun dropQueued(ids: List<Long>, reason: String, nowMs: Long) = 0
        }
        val report = StuckQueueAlert.inspect(dao, 10L * 60L * 1000L)
        org.junit.Assert.assertNotNull(report)
        org.junit.Assert.assertTrue(
            "a hold without a reason is the silent failure she objects to",
            report!!.reasonArabic.isNotBlank()
        )
    }
}
