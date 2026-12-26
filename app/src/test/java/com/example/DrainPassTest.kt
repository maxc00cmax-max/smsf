package com.example

import com.example.sms.DrainPass
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round six of the audit: a burst goes out back to back, not one batch per alarm.
 *
 * A pass takes another batch only while it is still sending and still inside its budget, so a hundred
 * messages do not wait fifteen minutes for the next alarm and the queue lock is never held for ever.
 */
class DrainPassTest {

    @Test
    fun aPassKeepsGoingWhileItIsSending() {
        assertTrue(DrainPass.shouldContinue(processed = 20, elapsedMs = 1_000L))
    }

    @Test
    fun aPassThatSentNothingStopsInsteadOfSpinning() {
        assertFalse(DrainPass.shouldContinue(processed = 0, elapsedMs = 1_000L))
    }

    @Test
    fun aPassStopsWhenItsBudgetIsSpent() {
        assertFalse(DrainPass.shouldContinue(processed = 20, elapsedMs = DrainPass.BUDGET_MS))
        assertFalse(DrainPass.shouldContinue(processed = 20, elapsedMs = DrainPass.BUDGET_MS + 1L))
        assertTrue(DrainPass.shouldContinue(processed = 20, elapsedMs = DrainPass.BUDGET_MS - 1L))
    }

    @Test
    fun aClockThatJumpsBackwardsDoesNotKeepThePassAlive() {
        assertFalse(DrainPass.shouldContinue(processed = 5, elapsedMs = -1L))
    }
}
