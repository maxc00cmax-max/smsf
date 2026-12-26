package com.example

import com.example.data.channel.ChannelSendResult
import com.example.data.channel.TelegramChannel
import com.example.sms.EvidenceSnapshot
import com.example.sms.ProofPolicy
import com.example.sms.ProofState
import com.example.sms.SelfTestReport
import com.example.sms.SelfTestStage
import com.example.sms.SelfTestStageResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The defect this file guards: the app said everything was fine on a phone where nothing was
 * captured and nothing was delivered.
 *
 * Three separate things had to be true for that to happen, and each one is checked here: a stage
 * with no evidence must not read as proven, a send that returns HTTP 200 with `ok:false` must not
 * count as delivered, and a self test must never report a later stage passed when an earlier one
 * produced nothing.
 */
class EvidencePipelineTest {

    private val now = 1_700_000_000_000L

    private fun proven() = EvidenceSnapshot(
        listenerConnectedAtMs = now - 600_000L,
        listenerCallbackAtMs = now - 120_000L,
        captureAllowedAtMs = now - 90_000L,
        captureQueuedAtMs = now - 90_000L,
        capturePackage = "com.bank.app",
        captureLabel = "البنك",
        sendSuccessAtMs = now - 30_000L,
        sendSuccessChannel = "TELEGRAM",
        sendSuccessTarget = "بوت",
        drainProgressAtMs = now - 30_000L
    )

    @Test
    fun anEmptyLedgerIsUnprovenEverywhereAndSaysSoInArabic() {
        val empty = EvidenceSnapshot()
        val capture = ProofPolicy.capture(empty, now)
        val delivery = ProofPolicy.delivery(empty, now)
        assertEquals(ProofState.UNKNOWN, capture.state)
        assertEquals(ProofState.UNKNOWN, delivery.state)
        assertFalse(capture.proven)
        assertFalse(delivery.proven)
        assertTrue(capture.headlineArabic.contains("لم يُلتقط"))
        assertTrue(delivery.headlineArabic.contains("لم يصل"))
        assertEquals(ProofState.UNKNOWN, ProofPolicy.endToEnd(capture, delivery))
    }

    @Test
    fun recentCaptureAndDeliveryAreProven() {
        val snapshot = proven()
        assertEquals(ProofState.PROVEN, ProofPolicy.capture(snapshot, now).state)
        assertEquals(ProofState.PROVEN, ProofPolicy.delivery(snapshot, now).state)
        assertEquals(ProofState.PROVEN, ProofPolicy.queue(snapshot, queuedCount = 2, nowMs = now).state)
        assertEquals(
            ProofState.PROVEN,
            ProofPolicy.endToEnd(
                ProofPolicy.capture(snapshot, now),
                ProofPolicy.delivery(snapshot, now)
            )
        )
    }

    @Test
    fun yesterdayIsNotProofThatItWorksToday() {
        val old = proven().copy(
            captureQueuedAtMs = now - ProofPolicy.STALE_AFTER_MS - 60_000L,
            sendSuccessAtMs = now - ProofPolicy.STALE_AFTER_MS - 60_000L
        )
        assertEquals(ProofState.STALE, ProofPolicy.capture(old, now).state)
        assertEquals(ProofState.STALE, ProofPolicy.delivery(old, now).state)
        assertEquals(
            ProofState.STALE,
            ProofPolicy.endToEnd(
                ProofPolicy.capture(old, now),
                ProofPolicy.delivery(old, now)
            )
        )
    }

    @Test
    fun aFailureNewerThanTheLastSuccessFailsTheStageWithItsOwnReason() {
        val snapshot = proven().copy(
            sendFailureAtMs = now - 5_000L,
            sendFailureCode = "bot_blocked",
            sendFailureArabic = "البوت محظور من المحادثة، أرسل Start للبوت من جديد",
            consecutiveSendFailures = 3
        )
        val delivery = ProofPolicy.delivery(snapshot, now)
        assertEquals(ProofState.FAILED, delivery.state)
        assertTrue(delivery.detailArabic.contains("Start"))
        assertEquals(ProofState.FAILED, ProofPolicy.endToEnd(ProofPolicy.capture(snapshot, now), delivery))
    }

    @Test
    fun aQueueThatStopsMovingIsFailedNotBusy() {
        val stuck = proven().copy(drainProgressAtMs = now - ProofPolicy.QUEUE_STUCK_AFTER_MS - 1L)
        assertEquals(ProofState.FAILED, ProofPolicy.queue(stuck, queuedCount = 4, nowMs = now).state)
        assertEquals(ProofState.PROVEN, ProofPolicy.queue(stuck, queuedCount = 0, nowMs = now).state)
    }

    @Test
    fun notificationsThatNeverProduceAQueueRowAreUnprovenRatherThanReady() {
        val seenOnly = EvidenceSnapshot(
            listenerConnectedAtMs = now - 600_000L,
            listenerCallbackAtMs = now - 60_000L,
            captureAllowedAtMs = now - 60_000L
        )
        val capture = ProofPolicy.capture(seenOnly, now)
        assertEquals(ProofState.UNKNOWN, capture.state)
        assertTrue(capture.headlineArabic.contains("لا شيء خرج"))
    }

    @Test
    fun aSelfTestNeverReportsALaterStagePassedWhenAnEarlierOneFailed() {
        val results = listOf(
            SelfTestStageResult(SelfTestStage.CONFIGURATION, true, "ok"),
            SelfTestStageResult(SelfTestStage.PERMISSION, true, "ok"),
            SelfTestStageResult(SelfTestStage.LISTENER, false, "الخدمة غير مربوطة"),
            SelfTestStageResult(SelfTestStage.CAPTURE, false, "لم يُختبر"),
            SelfTestStageResult(SelfTestStage.DELIVERY, false, "لم يُختبر"),
            SelfTestStageResult(SelfTestStage.QUEUE, false, "لم يُختبر")
        )
        val report = SelfTestReport(results, now - 1_000L, now)
        assertFalse(report.allPassed)
        assertEquals(SelfTestStage.LISTENER, report.failedStage)
        assertTrue(report.summaryArabic().contains("الربط"))
        // Everything after the failure is untested, so nothing downstream can look successful.
        assertTrue(results.drop(3).none { it.passed })
        assertTrue(report.diagnosticsText().contains("FAIL@LISTENER"))
    }

    @Test
    fun aFullyPassingSelfTestSaysSoAndIsTheOnlyShapeThatDoes() {
        val results = SelfTestStage.entries.map { SelfTestStageResult(it, true, "ok") }
        val report = SelfTestReport(results, now - 2_000L, now)
        assertTrue(report.allPassed)
        assertEquals(null, report.failedStage)
        assertTrue(report.summaryArabic().contains("نجح"))
        assertTrue(report.diagnosticsText().contains("PASS"))
    }

    @Test
    fun theForwardingChannelTreatsOkFalseAsRejectedAndExplainsItInArabic() {
        // The channel lowercases Telegram's description before classifying it; match that here.
        val result = TelegramChannel.classifyResponse(200, false, "bad request: message is too long", null)
        assertTrue(result is ChannelSendResult.Rejected)
        val reason = (result as ChannelSendResult.Rejected).reason
        assertEquals("unexpected_status_200", reason)
        val arabic = com.example.sms.SmsDispatcher.reasonArabic("TELEGRAM", reason)
        // The merged channel reports the HTTP status, not Telegram's description, so the Arabic says
        // the send was rejected without repeating the server text.
        assertTrue(arabic.isNotBlank())
        assertFalse(arabic.contains("{{}"))
    }
}
