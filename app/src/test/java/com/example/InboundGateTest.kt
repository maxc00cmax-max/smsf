package com.example

import com.example.data.MissedReason
import com.example.sms.InboundGate
import com.example.sms.InboundOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the app does with a message that arrives when it cannot forward it.
 *
 * The case that matters is the third one: forwarding is on, the shop is waiting for its payment
 * messages, and something (an expired licence, a failed integrity check, an unfinished rule) stops
 * the send. That message must leave a visible trace. The app used to drop it in silence.
 */
class InboundGateTest {

    private fun decide(
        forwardingEnabled: Boolean = true,
        smsForwardingEnabled: Boolean = true,
        licenseActive: Boolean = true,
        criticalThreat: Boolean = false,
        ruleVerified: Boolean = true,
        destinationReady: Boolean = true
    ) = InboundGate.evaluate(
        forwardingEnabled = forwardingEnabled,
        smsForwardingEnabled = smsForwardingEnabled,
        licenseActive = licenseActive,
        criticalThreat = criticalThreat,
        ruleVerified = ruleVerified,
        destinationReady = destinationReady
    )

    @Test
    fun forwardsWhenEveryPreconditionHolds() {
        assertEquals(InboundOutcome.FORWARD, decide().outcome)
        assertNull(decide().reason)
    }

    @Test
    fun ignoresInboundWhenTheShopIsNotForwarding() {
        // She chose capture-while-off: with the SMS source on, the message is kept in order and sent
        // when forwarding comes back. The SMS source switch itself still stops capture.
        assertEquals(InboundOutcome.HELD, decide(forwardingEnabled = false).outcome)
        assertEquals(InboundOutcome.IGNORE, decide(smsForwardingEnabled = false).outcome)
    }

    @Test
    fun recordsAnExpiredLicenceInsteadOfDroppingTheMessage() {
        val decision = decide(licenseActive = false)
        assertEquals(InboundOutcome.MISSED, decision.outcome)
        assertEquals(MissedReason.NOT_ACTIVATED, decision.reason)
    }

    @Test
    fun recordsAThreatInsteadOfDroppingTheMessage() {
        val decision = decide(criticalThreat = true)
        assertEquals(InboundOutcome.MISSED, decision.outcome)
        assertEquals(MissedReason.SECURITY_THREAT, decision.reason)
    }

    @Test
    fun recordsAnUnfinishedRuleOrDestination() {
        assertEquals(MissedReason.NOT_CONFIGURED, decide(ruleVerified = false).reason)
        assertEquals(MissedReason.NOT_CONFIGURED, decide(destinationReady = false).reason)
        assertEquals(InboundOutcome.MISSED, decide(destinationReady = false).outcome)
    }

    @Test
    fun aDeliberatelyOffShopIsNeverToldAboutEveryMessage() {
        // Forwarding off wins over every other reason: the shop is not waiting for anything, so
        // recording senders here would be surveillance, not help.
        // Off is off for capture of *missed* records, but the message itself is still kept, not dropped.
        assertEquals(InboundOutcome.HELD, decide(forwardingEnabled = false, licenseActive = false).outcome)
        assertEquals(InboundOutcome.IGNORE, decide(smsForwardingEnabled = false, criticalThreat = true).outcome)
    }

    @Test
    fun everyMissedReasonHasArabicCopy() {
        val reasons = listOf(
            MissedReason.NOT_ACTIVATED,
            MissedReason.SECURITY_THREAT,
            MissedReason.NOT_CONFIGURED,
            MissedReason.VAULT_UNAVAILABLE
        )
        reasons.forEach { reason ->
            val text = MissedReason.arabic(reason)
            assertTrue(text.isNotBlank())
            assertTrue(!text.contains(reason))
        }
        assertTrue(MissedReason.arabic("SOMETHING_NEW").isNotBlank())
    }
}
