package com.example

import com.example.core.BlockedReasonRelease
import com.example.sms.CaptureDecision
import com.example.sms.CaptureOutcome
import com.example.sms.NotificationCaptureLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A captured notification is never refused by the app's own state. It is held with the reason, and
 * the reason's event releases it. Only the shop's own filter refuses, and that refusal keeps the
 * text so the log can explain itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HeldCaptureAndReasonsTest {

    @Test
    fun `a capture held for want of a destination is released when a destination is saved`() {
        assertEquals(
            BlockedReasonRelease.Event.CONFIG_SAVED,
            BlockedReasonRelease.eventFor("no_destination")
        )
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.CONFIG_SAVED, "no_destination"))
        assertFalse(BlockedReasonRelease.clears(BlockedReasonRelease.Event.FORWARDING_ON, "no_destination"))
    }

    @Test
    fun `a capture held by a muted destination is released when a destination is saved`() {
        assertEquals(
            BlockedReasonRelease.Event.CONFIG_SAVED,
            BlockedReasonRelease.eventFor("destination_muted")
        )
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.CONFIG_SAVED, "destination_muted"))
        assertFalse(BlockedReasonRelease.clears(BlockedReasonRelease.Event.NETWORK_RETURNED, "destination_muted"))
    }

    @Test
    fun `every hold and every refusal has its own sentence`() {
        val texts = listOf(
            CaptureOutcome.NOT_MATCHED,
            CaptureOutcome.DESTINATION_NOT_READY,
            CaptureOutcome.DESTINATION_MUTED,
            CaptureOutcome.OUTSIDE_CAPTURE_POLICY
        ).map { decision(it).reasonArabic() }

        assertEquals("four states, four sentences", 4, texts.toSet().size)
        assertNotEquals(
            "the old catch-all sentence is gone",
            "لم تطابق قاعدة الإشعارات",
            decision(CaptureOutcome.NOT_MATCHED).reasonArabic()
        )
    }

    @Test
    fun `a refusal by the shop's filter keeps the text, not only the title`() {
        val entry = decision(CaptureOutcome.NOT_MATCHED, body = "تم إيداع 100 جنيه في حسابك")

        val restored = NotificationCaptureLog.decode(NotificationCaptureLog.encode(listOf(entry)))

        assertEquals(1, restored.size)
        assertEquals("تم إيداع 100 جنيه في حسابك", restored.first().body)
        assertEquals(CaptureOutcome.NOT_MATCHED, restored.first().outcome)
    }

    @Test
    fun `held capture reason with package suffix still releases on CONFIG_SAVED`() {
        assertEquals(
            BlockedReasonRelease.Event.CONFIG_SAVED,
            BlockedReasonRelease.eventFor("no_destination:com.whatsapp")
        )
        assertTrue(
            BlockedReasonRelease.clears(
                BlockedReasonRelease.Event.CONFIG_SAVED,
                "no_matching_destination:com.bank.app"
            )
        )
        assertTrue(
            BlockedReasonRelease.clears(
                BlockedReasonRelease.Event.CONFIG_SAVED,
                "destination_muted:com.vodafone.cash"
            )
        )
    }

    @Test
    fun `bindHeldRowForRetry binds blank-channel held capture and preserves order and text`() =
        kotlinx.coroutines.runBlocking {
            val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            val db = androidx.room.Room.inMemoryDatabaseBuilder(
                context,
                com.example.data.AppDatabase::class.java
            ).allowMainThreadQueries().build()
            try {
                val dao = db.smsDispatchDao()
                val createdAt = 1_700_000_000_000L
                val heldId = dao.insert(
                    com.example.data.SmsDispatchEntity(
                        originalSender = "BankApp",
                        matchedSection = "BankApp",
                        messageBody = "تحويل 500 جنيه",
                        targetPhone = "",
                        subscriptionId = -1,
                        dedupeHash = "hash-held-1",
                        destinationId = "",
                        destinationLabel = "",
                        channel = "",
                        status = com.example.data.DispatchStatus.FAILED,
                        errorReason = "no_destination:com.bank.app",
                        createdAtMs = createdAt,
                        updatedAtMs = createdAt
                    )
                )
                val boundRows = dao.bindHeldRowForRetry(
                    id = heldId,
                    destinationId = "bot-1",
                    destinationLabel = "بوت البنك",
                    channel = "TELEGRAM",
                    targetPhone = "",
                    sendSubscriptionId = -1,
                    nowMs = createdAt + 10_000L
                )
                assertEquals(1, boundRows)
                val updated = dao.getById(heldId)!!
                assertEquals(com.example.data.DispatchStatus.PENDING, updated.status)
                assertEquals("TELEGRAM", updated.channel)
                assertEquals("bot-1", updated.destinationId)
                assertEquals("بوت البنك", updated.destinationLabel)
                assertEquals("تحويل 500 جنيه", updated.messageBody)
                assertEquals(createdAt, updated.createdAtMs)
                assertEquals("no_destination:com.bank.app", updated.errorReason)

                // Already-bound row must not be overwritten by bindHeldRowForRetry.
                val secondAttempt = dao.bindHeldRowForRetry(
                    id = heldId,
                    destinationId = "bot-2",
                    destinationLabel = "بوت آخر",
                    channel = "TELEGRAM",
                    targetPhone = "",
                    sendSubscriptionId = -1,
                    nowMs = createdAt + 20_000L
                )
                assertEquals(0, secondAttempt)
            } finally {
                db.close()
            }
        }

    private fun decision(outcome: CaptureOutcome, body: String = "") = CaptureDecision(
        packageName = "com.whatsapp",
        appLabel = "WhatsApp",
        title = "رسالة جديدة",
        outcome = outcome,
        detail = "",
        timestampMs = 1_700_000_000_000L,
        body = body
    )
}
