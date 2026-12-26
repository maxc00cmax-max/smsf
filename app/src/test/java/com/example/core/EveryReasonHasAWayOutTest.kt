package com.example.core

import com.example.sms.InboundGate
import com.example.sms.InboundOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No held row may be a dead end, and nothing may be deleted. Both are her rules.
 */
class EveryReasonHasAWayOutTest {

    private val everyReasonInTheApp = listOf(
        "no_network", "no_network_vpn", "network_timeout", "network_tls", "network_error",
        "telegram_unavailable", "rate_limited", "unconfirmed_delivery", "unconfirmed_delivery_vpn",
        "forwarding_off", "destination_unavailable", "not_connected", "token_rejected",
        "bot_blocked", "bot_not_in_chat", "chat_not_found", "chat_migrated", "sms_filter_blank",
        "notif_filter_impossible", "both_sources_off", "pool_exhausted", "sms_permission_missing",
        "sim_unavailable", "invalid_target_phone"
    )

    @Test
    fun everyReasonHasAnEventThatClearsIt() {
        val unmapped = BlockedReasonRelease.unmapped(everyReasonInTheApp)
        assertTrue("reasons with no way out: $unmapped", unmapped.isEmpty())
    }

    @Test
    fun theNetworkReturningReleasesANetworkHold() {
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.NETWORK_RETURNED, "no_network"))
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.NETWORK_RETURNED, "no_network_vpn"))
        assertFalse(BlockedReasonRelease.clears(BlockedReasonRelease.Event.NETWORK_RETURNED, "token_rejected"))
    }

    @Test
    fun aFixedBotIsReleasedBySavingTheConfiguration() {
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.CONFIG_SAVED, "bot_blocked"))
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.CONFIG_SAVED, "chat_not_found"))
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.CONFIG_SAVED, "both_sources_off"))
    }

    @Test
    fun forwardingOnReleasesAForwardingHold() {
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.FORWARDING_ON, "forwarding_off"))
    }

    @Test
    fun aGrantedPermissionAndAReturningSimEachReleaseTheirOwn() {
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.PERMISSION_GRANTED, "sms_permission_missing"))
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.SIM_PRESENT, "sim_unavailable"))
    }

    @Test
    fun aReasonWithASuffixStillMatchesItsEvent() {
        assertTrue(BlockedReasonRelease.clears(BlockedReasonRelease.Event.CONFIG_SAVED, "chat_not_found: -100123"))
    }

    @Test
    fun captureContinuesWhileForwardingIsOff() {
        val decision = InboundGate.evaluate(
            forwardingEnabled = false,
            smsForwardingEnabled = true,
            licenseActive = true,
            criticalThreat = false,
            ruleVerified = true,
            destinationReady = true
        )
        assertEquals(InboundOutcome.HELD, decision.outcome)
    }

    @Test
    fun theSmsSourceSwitchStillStopsCapture() {
        val decision = InboundGate.evaluate(
            forwardingEnabled = true,
            smsForwardingEnabled = false,
            licenseActive = true,
            criticalThreat = false,
            ruleVerified = true,
            destinationReady = true
        )
        assertEquals(InboundOutcome.IGNORE, decision.outcome)
    }

    @Test
    fun theStorageNumberIsReportedNotTrimmed() {
        val reading = StorageFootprint.Reading(rows = 25_000L, bytes = 250L * 1024L * 1024L)
        assertTrue(reading.arabic.contains("25000"))
        assertTrue(reading.warningArabic!!.contains("القرار قرارك"))
        assertEquals(null, StorageFootprint.Reading(rows = 10L, bytes = 1024L).warningArabic)
    }
}
