package com.example

import com.example.ui.user.CapabilityStatusPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one place that answers "is this capability on, and will it actually work".
 *
 * The case that matters is on-but-blocked: a switch is on, so the shop believes it is covered,
 * while a revoked permission or an untested rule means nothing is going out.
 */
class CapabilityStatusPolicyTest {

    @Test
    fun aFullyConfiguredCapabilityIsReady() {
        val state = CapabilityStatusPolicy.smsInbox(
            forwardingEnabled = true,
            smsEnabled = true,
            canReadSms = true,
            canReceiveSms = true,
            ruleVerified = true,
            destinationReady = true
        )
        assertTrue(state.enabled)
        assertTrue(state.ready)
        assertNull(state.blockingReason)
        assertFalse(state.needsAttention)
    }

    @Test
    fun onButMissingAPermissionNeedsAttention() {
        val state = CapabilityStatusPolicy.smsInbox(
            forwardingEnabled = true,
            smsEnabled = true,
            canReadSms = false,
            canReceiveSms = true,
            ruleVerified = true,
            destinationReady = true
        )
        assertTrue(state.enabled)
        assertFalse(state.ready)
        assertTrue(state.needsAttention)
        assertEquals("لم يُمنح إذن قراءة الرسائل — لا يمكن التقاط ما فات", state.blockingReason)
    }

    @Test
    fun offIsNotAnError() {
        val state = CapabilityStatusPolicy.notifications(
            captureEnabled = false,
            listenerConnected = false,
            selectedApps = emptySet(),
            ruleVerified = false,
            destinationReady = false
        )
        assertFalse(state.enabled)
        assertFalse(state.ready)
        assertFalse(state.needsAttention)
    }

    @Test
    fun theFirstBlockingReasonIsTheOneShown() {
        val state = CapabilityStatusPolicy.notifications(
            captureEnabled = true,
            listenerConnected = false,
            selectedApps = emptySet(),
            ruleVerified = false,
            destinationReady = false
        )
        assertEquals("لم يُمنح إذن قراءة الإشعارات", state.blockingReason)
    }

    @Test
    fun everyCapabilityIsReadyWhenEverythingIsInPlace() {
        assertTrue(CapabilityStatusPolicy.notifications(true, true, setOf("com.bank"), true, true).ready)
        assertTrue(CapabilityStatusPolicy.telegram(true, true, true).ready)
        assertTrue(CapabilityStatusPolicy.smsDelivery(true, true, true, true).ready)
    }

    @Test
    fun captureAllIsReadyWithNoAppSelected() {
        val state = CapabilityStatusPolicy.notifications(
            captureEnabled = true,
            listenerConnected = true,
            selectedApps = emptySet(),
            ruleVerified = true,
            destinationReady = true,
            captureAll = true
        )
        assertTrue(state.ready)
        assertNull(state.blockingReason)
    }

    @Test
    fun withoutCaptureAllAnEmptySelectionStillBlocks() {
        val state = CapabilityStatusPolicy.notifications(
            captureEnabled = true,
            listenerConnected = true,
            selectedApps = emptySet(),
            ruleVerified = true,
            destinationReady = true,
            captureAll = false
        )
        assertFalse(state.ready)
        assertEquals("لم تختر أي تطبيق لقراءة إشعاراته", state.blockingReason)
    }

    @Test
    fun telegramSelectedWithoutBotStaysOnAndExplainsMissingBot() {
        val state = CapabilityStatusPolicy.telegram(
            forwardingEnabled = false,
            connected = false,
            destinationReady = false,
            telegramSelected = true
        )
        assertTrue(state.enabled)
        assertFalse(state.ready)
        assertTrue(state.needsAttention)
        assertTrue(state.blockingReason.orEmpty().contains("ربط بوت تليجرام"))
    }

    @Test
    fun telegramSelectedWithBotButForwardingOffExplainsMasterSwitch() {
        val state = CapabilityStatusPolicy.telegram(
            forwardingEnabled = false,
            connected = true,
            destinationReady = true,
            telegramSelected = true
        )
        assertTrue(state.enabled)
        assertFalse(state.ready)
        assertTrue(state.blockingReason.orEmpty().contains("التحويل الرئيسية"))
    }
}
