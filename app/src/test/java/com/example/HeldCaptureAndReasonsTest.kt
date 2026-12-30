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
