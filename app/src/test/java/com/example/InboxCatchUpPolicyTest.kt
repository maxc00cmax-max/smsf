package com.example

import com.example.sms.InboxCatchUpPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The watermark that stops the inbox catch-up from forwarding the same message twice.
 *
 * Two failures matter here and both are visible to a customer: forwarding months of old messages
 * the first time the app runs, and re-forwarding a message every time the scan runs.
 */
class InboxCatchUpPolicyTest {

    private val base = 1_700_000_000_000L

    @Test
    fun aFirstRunAnchorsAtNowAndForwardsNothingOlder() {
        assertEquals(base, InboxCatchUpPolicy.watermarkFor(storedMs = 0L, nowMs = base))
        assertFalse(InboxCatchUpPolicy.isNewer(messageMs = base - 1L, watermarkMs = base))
    }

    @Test
    fun aStoredWatermarkIsKept() {
        val stored = base - 60_000L
        assertEquals(stored, InboxCatchUpPolicy.watermarkFor(storedMs = stored, nowMs = base))
        assertTrue(InboxCatchUpPolicy.isNewer(messageMs = stored + 1L, watermarkMs = stored))
    }

    @Test
    fun theWatermarkOnlyMovesForward() {
        assertEquals(
            base - InboxCatchUpPolicy.WATERMARK_OVERLAP_MS,
            InboxCatchUpPolicy.nextWatermark(currentMs = base - 600_000L, nowMs = base)
        )
        // A clock that went backwards must not reopen the window and replay messages.
        assertEquals(base, InboxCatchUpPolicy.nextWatermark(currentMs = base, nowMs = base - 60_000L))
    }

    @Test
    fun theWatermarkLagsNowSoAScanCannotSkipAMessageThatLandsWhileItRuns() {
        // A message that arrives while the scan is reading the inbox is newer than the query but
        // would be older than a watermark pinned to now. The lag keeps it inside the next scan,
        // and the 24h dedupe stops the overlap from forwarding anything twice.
        val watermark = InboxCatchUpPolicy.nextWatermark(currentMs = base - 600_000L, nowMs = base)
        assertTrue(InboxCatchUpPolicy.isNewer(messageMs = base - 1L, watermarkMs = watermark))
        assertTrue(InboxCatchUpPolicy.isNewer(messageMs = base, watermarkMs = watermark))
        assertFalse(InboxCatchUpPolicy.isNewer(messageMs = base - 120_000L, watermarkMs = watermark))
    }

    @Test
    fun aMessageExactlyOnTheWatermarkIsNotNew() {
        assertFalse(InboxCatchUpPolicy.isNewer(messageMs = base, watermarkMs = base))
        assertTrue(InboxCatchUpPolicy.isNewer(messageMs = base + 1L, watermarkMs = base))
    }
}
