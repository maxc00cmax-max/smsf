package com.example

import com.example.sms.CaptureDecision
import com.example.sms.CaptureOutcome
import com.example.sms.NotificationCaptureLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The capture log is the answer to "the message never arrived and I cannot tell why".
 *
 * Every outcome has to have a sentence a shop owner understands, the log has to stay bounded, and
 * what was written has to survive a restart, otherwise the reason is only visible until the next
 * reboot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationCaptureLogTest {

    private val context = RuntimeEnvironment.getApplication()

    private fun decision(
        outcome: CaptureOutcome,
        packageName: String = "com.bank.app",
        title: String = "تحويل"
    ) = CaptureDecision(
        packageName = packageName,
        appLabel = "البنك",
        title = title,
        outcome = outcome,
        detail = "",
        timestampMs = 1_700_000_000_000L
    )

    @Test
    fun everyOutcomeHasAReasonAShopCanRead() {
        CaptureOutcome.entries.forEach { outcome ->
            val reason = decision(outcome).reasonArabic()
            assertTrue("$outcome has no reason", reason.isNotBlank())
        }
    }

    @Test
    fun onlyForwardedCountsAsForwarded() {
        assertTrue(decision(CaptureOutcome.FORWARDED).forwarded)
        assertFalse(decision(CaptureOutcome.NOT_MATCHED).forwarded)
        assertFalse(decision(CaptureOutcome.DUPLICATE_RECENT).forwarded)
    }

    @Test
    fun theLogKeepsTheNewestEntriesAndDropsTheOldest() {
        var entries = emptyList<CaptureDecision>()
        repeat(NotificationCaptureLog.MAX_ENTRIES + 5) { index ->
            entries = NotificationCaptureLog.prepend(entries, decision(CaptureOutcome.FORWARDED, title = "t$index"))
        }
        assertEquals(NotificationCaptureLog.MAX_ENTRIES, entries.size)
        assertEquals("t${NotificationCaptureLog.MAX_ENTRIES + 4}", entries.first().title)
        assertFalse(entries.any { it.title == "t0" })
    }

    @Test
    fun whatWasWrittenComesBackWithEveryField() {
        val encoded = NotificationCaptureLog.encode(
            listOf(decision(CaptureOutcome.NOT_MATCHED, packageName = "com.wallet", title = "شراء"))
        )
        val decoded = NotificationCaptureLog.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals("com.wallet", decoded[0].packageName)
        assertEquals("البنك", decoded[0].appLabel)
        assertEquals("شراء", decoded[0].title)
        assertEquals(CaptureOutcome.NOT_MATCHED, decoded[0].outcome)
        assertEquals(1_700_000_000_000L, decoded[0].timestampMs)
    }

    @Test
    fun rubbishInStorageDoesNotCrashTheListener() {
        assertTrue(NotificationCaptureLog.decode("").isEmpty())
        assertTrue(NotificationCaptureLog.decode("not json").isEmpty())
        assertTrue(NotificationCaptureLog.decode("""[{"outcome":"SOMETHING_ELSE"}]""").isEmpty())
    }

    @Test
    fun recordingAndClearingWorksThroughTheStore() {
        NotificationCaptureLog.clear(context)
        NotificationCaptureLog.record(context, decision(CaptureOutcome.FORWARDED))
        NotificationCaptureLog.record(context, decision(CaptureOutcome.NO_TEXT))
        assertEquals(2, NotificationCaptureLog.entries.value.size)
        assertEquals(CaptureOutcome.NO_TEXT, NotificationCaptureLog.entries.value.first().outcome)

        NotificationCaptureLog.clear(context)
        assertTrue(NotificationCaptureLog.entries.value.isEmpty())
    }
}
