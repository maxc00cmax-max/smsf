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

    @Test
    fun telegramFlagsClosedRouteNoInternetRestrictedDataStoppedServiceAndLatestError() {
        val closedRoute = CapabilityStatusPolicy.telegram(
            forwardingEnabled = true,
            connected = true,
            destinationReady = true,
            telegramSelected = true,
            hasActiveRoute = false
        )
        assertFalse(closedRoute.ready)
        assertTrue(closedRoute.blockingReason.orEmpty().contains("مغلق"))

        val noInternet = CapabilityStatusPolicy.telegram(
            forwardingEnabled = true,
            connected = true,
            destinationReady = true,
            telegramSelected = true,
            internetAvailable = false
        )
        assertFalse(noInternet.ready)
        assertTrue(noInternet.blockingReason.orEmpty().contains("الإنترنت"))

        val restrictedData = CapabilityStatusPolicy.telegram(
            forwardingEnabled = true,
            connected = true,
            destinationReady = true,
            telegramSelected = true,
            backgroundDataAllowed = false
        )
        assertFalse(restrictedData.ready)
        assertTrue(restrictedData.blockingReason.orEmpty().contains("الخلفية"))

        val stoppedService = CapabilityStatusPolicy.telegram(
            forwardingEnabled = true,
            connected = true,
            destinationReady = true,
            telegramSelected = true,
            serviceRunning = false
        )
        assertFalse(stoppedService.ready)
        assertTrue(stoppedService.blockingReason.orEmpty().contains("الخدمة") || stoppedService.blockingReason.orEmpty().contains("خدمة"))

        val latestError = CapabilityStatusPolicy.telegram(
            forwardingEnabled = true,
            connected = true,
            destinationReady = true,
            telegramSelected = true,
            lastTelegramError = "chat not found"
        )
        assertFalse(latestError.ready)
        assertTrue(latestError.blockingReason.orEmpty().contains("chat not found"))
    }

    @Test
    fun notificationsFlagsDisconnectedListenerMissingKeywordAndMasterSwitchOff() {
        val disconnected = CapabilityStatusPolicy.notifications(
            captureEnabled = true,
            listenerConnected = false,
            selectedApps = setOf("com.bank"),
            ruleVerified = true,
            destinationReady = true,
            accessGranted = true
        )
        assertFalse(disconnected.ready)
        assertTrue(disconnected.blockingReason.orEmpty().contains("منفصلة"))

        val missingKeyword = CapabilityStatusPolicy.notifications(
            captureEnabled = true,
            listenerConnected = true,
            selectedApps = setOf("com.bank"),
            ruleVerified = true,
            destinationReady = true,
            hasScope = false
        )
        assertFalse(missingKeyword.ready)
        assertTrue(missingKeyword.blockingReason.orEmpty().contains("كلمة مفتاحية"))

        val masterOff = CapabilityStatusPolicy.notifications(
            captureEnabled = true,
            listenerConnected = true,
            selectedApps = setOf("com.bank"),
            ruleVerified = true,
            destinationReady = true,
            forwardingEnabled = false
        )
        assertTrue(masterOff.enabled)
        assertFalse(masterOff.ready)
        assertTrue(masterOff.blockingReason.orEmpty().contains("التحويل الرئيسية"))
    }

    @Test
    fun smsInboxStaysOnWhenMasterSwitchOffAndFlagsMissingTarget() {
        val masterOff = CapabilityStatusPolicy.smsInbox(
            forwardingEnabled = false,
            smsEnabled = true,
            canReadSms = true,
            canReceiveSms = true,
            ruleVerified = true,
            destinationReady = true
        )
        assertTrue(masterOff.enabled)
        assertFalse(masterOff.ready)
        assertTrue(masterOff.blockingReason.orEmpty().contains("التحويل الرئيسية"))

        val noTarget = CapabilityStatusPolicy.smsInbox(
            forwardingEnabled = true,
            smsEnabled = true,
            canReadSms = true,
            canReceiveSms = true,
            ruleVerified = true,
            destinationReady = true,
            hasSmsTarget = false
        )
        assertFalse(noTarget.ready)
        assertTrue(noTarget.blockingReason.orEmpty().contains("مرسل أو صندوق"))
    }

    @Test
    fun smsDeliveryReflectsChannelSelectionAndDisabledDestination() {
        val telegramOnly = CapabilityStatusPolicy.smsDelivery(
            forwardingEnabled = true,
            canSendSms = true,
            targetVerified = true,
            destinationReady = true,
            smsSelected = false,
            smsDestinationEnabled = true
        )
        assertFalse(telegramOnly.enabled)
        assertFalse(telegramOnly.ready)
        assertFalse(telegramOnly.needsAttention)

        val disabledSmsDest = CapabilityStatusPolicy.smsDelivery(
            forwardingEnabled = true,
            canSendSms = true,
            targetVerified = true,
            destinationReady = true,
            smsSelected = true,
            smsDestinationEnabled = false
        )
        assertTrue(disabledSmsDest.enabled)
        assertFalse(disabledSmsDest.ready)
        assertTrue(disabledSmsDest.blockingReason.orEmpty().contains("معطّلة"))
    }
}
