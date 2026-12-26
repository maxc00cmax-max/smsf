package com.example

import android.content.Context
import com.example.sms.EvidenceLedger
import com.example.sms.EvidenceSnapshot
import com.example.sms.ProofPolicy
import com.example.sms.ProofState
import com.example.sms.TelegramProbe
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
 * The ledger has to survive the thing that actually happens on her phone: Android kills the process
 * and starts it again. Evidence kept only in memory would reset to "nothing ever worked" on every
 * restart, which is the same false picture in the other direction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EvidenceLedgerStoreTest {

    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun reset() {
        EvidenceLedger.clear(context)
    }

    @Test
    fun aRecordedCaptureAndDeliveryAreVisibleInTheSnapshot() {
        val before = System.currentTimeMillis()
        EvidenceLedger.onListenerConnected(context)
        EvidenceLedger.onCaptureQueued(context, "com.bank.app", "البنك")
        EvidenceLedger.onSendSuccess(context, "TELEGRAM", "بوت الرئيسي")
        EvidenceLedger.onDrain(context, progressed = true)

        val snapshot = EvidenceLedger.snapshot(context)
        assertTrue(snapshot.captureQueuedAtMs >= before)
        assertEquals("com.bank.app", snapshot.capturePackage)
        assertEquals("البنك", snapshot.captureLabel)
        assertTrue(snapshot.sendSuccessAtMs >= before)
        assertEquals("بوت الرئيسي", snapshot.sendSuccessTarget)
        assertTrue(snapshot.drainProgressAtMs >= before)

        val capture = ProofPolicy.capture(snapshot, System.currentTimeMillis())
        val delivery = ProofPolicy.delivery(snapshot, System.currentTimeMillis())
        assertEquals(ProofState.PROVEN, capture.state)
        assertEquals(ProofState.PROVEN, delivery.state)
    }

    @Test
    fun aFailureIsRecordedWithItsReasonAndCountsUp() {
        EvidenceLedger.onSendFailure(context, "bot_blocked", "البوت محظور من المحادثة")
        EvidenceLedger.onSendFailure(context, "bot_blocked", "البوت محظور من المحادثة")
        val snapshot = EvidenceLedger.snapshot(context)
        assertEquals(2, snapshot.consecutiveSendFailures)
        assertEquals("bot_blocked", snapshot.sendFailureCode)
        assertEquals(ProofState.FAILED, ProofPolicy.delivery(snapshot, System.currentTimeMillis()).state)
    }

    @Test
    fun aSuccessClearsTheFailureStreak() {
        EvidenceLedger.onSendFailure(context, "no_network", "لا يوجد إنترنت")
        EvidenceLedger.onSendSuccess(context, "TELEGRAM", "بوت")
        val snapshot = EvidenceLedger.snapshot(context)
        assertEquals(0, snapshot.consecutiveSendFailures)
        assertEquals(ProofState.PROVEN, ProofPolicy.delivery(snapshot, System.currentTimeMillis()).state)
    }

    @Test
    fun whatWasRecordedIsWrittenToDiskAndDecodesBackToTheSameThing() {
        EvidenceLedger.onCaptureQueued(context, "com.whatsapp", "واتساب")
        EvidenceLedger.onSendSuccess(context, "TELEGRAM", "بوت")
        val expected = EvidenceLedger.snapshot(context)

        val prefs = context.getSharedPreferences("hisn_pipeline_evidence", Context.MODE_PRIVATE)
        val deadline = System.currentTimeMillis() + 3_000L
        var raw = ""
        var decoded = EvidenceSnapshot()
        // The writer is a background thread, so poll for the value we actually wrote rather than the
        // first non-empty one: the cleared snapshot can land first.
        while (System.currentTimeMillis() < deadline) {
            raw = prefs.getString("snapshot", "").orEmpty()
            if (raw.isNotEmpty()) {
                decoded = EvidenceLedger.decode(raw)
                // Two writes are queued (capture, then send), so wait for the whole snapshot rather
                // than the first field that happens to match.
                if (decoded == expected) break
            }
            Thread.sleep(25L)
        }
        assertTrue("the snapshot was never persisted", raw.isNotEmpty())
        assertEquals(expected.capturePackage, decoded.capturePackage)
        assertEquals(expected.captureLabel, decoded.captureLabel)
        assertEquals(expected.sendSuccessTarget, decoded.sendSuccessTarget)
        assertEquals(expected.captureQueuedAtMs, decoded.captureQueuedAtMs)
    }

    @Test
    fun aCorruptOrEmptyBlobDecodesToAnEmptySnapshotRatherThanThrowing() {
        assertEquals(EvidenceSnapshot(), EvidenceLedger.decode(""))
        assertEquals(EvidenceSnapshot(), EvidenceLedger.decode("not json"))
        assertEquals(EvidenceSnapshot(), EvidenceLedger.decode("{}"))
    }

    @Test
    fun httpSuccessWithOkFalseIsARefusalNotADelivery() {
        // Telegram does return 200 with ok:false. Treating it as sent was one way the app could look
        // healthy while nothing reached her.
        val refused = TelegramProbe.parse(200, """{"ok":false,"description":"Bad Request: chat not found"}""")
        assertFalse(refused.delivered)
        assertEquals("chat_not_found", refused.failureCode())

        val accepted = TelegramProbe.parse(200, """{"ok":true,"result":{"message_id":7}}""")
        assertTrue(accepted.delivered)
        assertEquals("delivered", accepted.failureCode())

        val blocked = TelegramProbe.parse(403, """{"ok":false,"description":"Forbidden: bot was blocked by the user"}""")
        assertEquals("bot_blocked", blocked.failureCode())

        val unauthorized = TelegramProbe.parse(401, """{"ok":false,"description":"Unauthorized"}""")
        assertEquals("token_rejected", unauthorized.failureCode())

        val offline = TelegramProbe.parse(0, "")
        assertFalse(offline.delivered)
    }

    @Test
    fun aDisconnectNewerThanTheConnectMeansTheListenerIsDown() {
        val down = EvidenceSnapshot(listenerConnectedAtMs = 100L, listenerDisconnectedAtMs = 200L)
        assertTrue(down.listenerDown())
        val up = EvidenceSnapshot(listenerConnectedAtMs = 200L, listenerDisconnectedAtMs = 100L)
        assertTrue(!up.listenerDown())
        assertTrue(EvidenceSnapshot().listenerDown())
    }
}
