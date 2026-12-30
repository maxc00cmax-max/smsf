package com.example

import com.example.sms.HealthStateWatch
import com.example.sms.ListenerRecoveryPolicy
import com.example.sms.ListenerRecoveryPolicy.RecoveryAction
import com.example.sms.SmsForwardService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ListenerRecoveryAndAutoRestartTest {

    @Before
    fun setUp() {
        ListenerRecoveryPolicy.resetForTest()
    }

    @Test
    fun `decide returns NONE when access missing or already connected`() {
        assertEquals(
            RecoveryAction.NONE,
            ListenerRecoveryPolicy.decide(
                accessGranted = false,
                connected = false,
                lastRebindMs = 0L,
                lastResetMs = 0L,
                consecutiveFailures = 5,
                nowMs = 100_000L,
                force = true
            )
        )
        assertEquals(
            RecoveryAction.NONE,
            ListenerRecoveryPolicy.decide(
                accessGranted = true,
                connected = true,
                lastRebindMs = 0L,
                lastResetMs = 0L,
                consecutiveFailures = 5,
                nowMs = 100_000L,
                force = true
            )
        )
    }

    @Test
    fun `decide requests rebind first and throttles inside min interval`() {
        assertEquals(
            RecoveryAction.REQUEST_REBIND,
            ListenerRecoveryPolicy.decide(
                accessGranted = true,
                connected = false,
                lastRebindMs = 0L,
                lastResetMs = 0L,
                consecutiveFailures = 0,
                nowMs = 50_000L
            )
        )
        assertEquals(
            RecoveryAction.NONE,
            ListenerRecoveryPolicy.decide(
                accessGranted = true,
                connected = false,
                lastRebindMs = 50_000L,
                lastResetMs = 0L,
                consecutiveFailures = 1,
                nowMs = 50_000L + ListenerRecoveryPolicy.MIN_REBIND_INTERVAL_MS - 1L
            )
        )
        assertEquals(
            RecoveryAction.REQUEST_REBIND,
            ListenerRecoveryPolicy.decide(
                accessGranted = true,
                connected = false,
                lastRebindMs = 50_000L,
                lastResetMs = 0L,
                consecutiveFailures = 1,
                nowMs = 50_000L + ListenerRecoveryPolicy.MIN_REBIND_INTERVAL_MS
            )
        )
    }

    @Test
    fun `decide escalates to component toggle after repeated failures and respects cooldown`() {
        val now = 1_000_000L
        assertEquals(
            RecoveryAction.COMPONENT_TOGGLE_RESET,
            ListenerRecoveryPolicy.decide(
                accessGranted = true,
                connected = false,
                lastRebindMs = now - 5_000L,
                lastResetMs = 0L,
                consecutiveFailures = ListenerRecoveryPolicy.FAILURES_BEFORE_COMPONENT_RESET,
                nowMs = now
            )
        )
        // Inside reset cooldown it falls back to normal REQUEST_REBIND (once rebind interval elapses).
        assertEquals(
            RecoveryAction.REQUEST_REBIND,
            ListenerRecoveryPolicy.decide(
                accessGranted = true,
                connected = false,
                lastRebindMs = now - ListenerRecoveryPolicy.MIN_REBIND_INTERVAL_MS,
                lastResetMs = now - 60_000L,
                consecutiveFailures = ListenerRecoveryPolicy.FAILURES_BEFORE_COMPONENT_RESET + 3,
                nowMs = now
            )
        )
        // When component reset is disabled, it never escalates to toggle reset.
        assertEquals(
            RecoveryAction.REQUEST_REBIND,
            ListenerRecoveryPolicy.decide(
                accessGranted = true,
                connected = false,
                lastRebindMs = now - ListenerRecoveryPolicy.MIN_REBIND_INTERVAL_MS,
                lastResetMs = 0L,
                consecutiveFailures = 10,
                nowMs = now,
                force = true,
                allowComponentReset = false
            )
        )
    }

    @Test
    fun `onConnected resets escalation counter`() {
        val t0 = 2_000_000L
        ListenerRecoveryPolicy.onDisconnectedOrFailed()
        ListenerRecoveryPolicy.onDisconnectedOrFailed()
        ListenerRecoveryPolicy.onConnected()

        assertEquals(
            RecoveryAction.REQUEST_REBIND,
            ListenerRecoveryPolicy.decideAndRecord(
                accessGranted = true,
                connected = false,
                nowMs = t0
            )
        )
    }

    @Test
    fun `service loop speeds up to 15s when listener needs recovery even if queue is empty`() {
        assertEquals(300_000L, SmsForwardService.nextLoopDelayMs(queuedCount = 0, listenerNeedsRecovery = false))
        assertEquals(15_000L, SmsForwardService.nextLoopDelayMs(queuedCount = 0, listenerNeedsRecovery = true))
        assertEquals(15_000L, SmsForwardService.nextLoopDelayMs(queuedCount = 2, listenerNeedsRecovery = false))
    }

    @Test
    fun `health watch detects service down and listener down transitions and recovery`() {
        val broken = HealthStateWatch.evaluate(
            HealthStateWatch.Input(
                forwardingEnabled = true,
                heldCount = 0,
                heldReason = "",
                internetAvailable = true,
                serviceRunning = false,
                listenerConnected = false,
                notificationSourceEnabled = true,
                missingPermissionArabic = "",
                lastDeliveryFailureArabic = ""
            )
        )
        assertTrue(HealthStateWatch.Signal.SERVICE_DOWN in broken.signals)
        assertTrue(HealthStateWatch.Signal.LISTENER_DOWN in broken.signals)

        val (added, removed) = HealthStateWatch.change(emptySet(), broken.signals)
        assertEquals(setOf(HealthStateWatch.Signal.SERVICE_DOWN, HealthStateWatch.Signal.LISTENER_DOWN), added)
        assertTrue(removed.isEmpty())

        val recovered = HealthStateWatch.change(broken.signals, emptySet())
        assertTrue(recovered.first.isEmpty())
        assertEquals(broken.signals, recovered.second)
        val text = HealthStateWatch.recoveryArabic(recovered.second, "10:40")
        assertTrue(text.contains("خدمة التحويل متوقفة"))
        assertTrue(text.contains("خدمة الإشعارات غير متصلة"))
    }
}
