package com.example.sms

import com.example.data.MissedReason

/** What the receiver does with the messages it just received. */
enum class InboundOutcome {
    /** Every precondition holds: enqueue the message for forwarding. */
    FORWARD,

    /** The shop is not expecting forwarding right now, so the message is not the app's business. */
    IGNORE,

    /** The shop expects forwarding but it cannot happen: record it so the gap is visible. */
    MISSED
}

data class InboundDecision(val outcome: InboundOutcome, val reason: String?) {
    companion object {
        val Ignored = InboundDecision(InboundOutcome.IGNORE, null)
        val Forward = InboundDecision(InboundOutcome.FORWARD, null)
        fun missed(reason: String) = InboundDecision(InboundOutcome.MISSED, reason)
    }
}

/**
 * The single decision that stands between an inbound SMS and the queue.
 *
 * It used to be five early returns inside the receiver, and every one of them dropped the message
 * without a trace. Keeping the rule here makes it a pure function that can be tested, and lets the
 * receiver tell the difference between "this shop is not forwarding" (nothing to report) and "this
 * shop is forwarding but something stopped it" (the shop must be told).
 */
object InboundGate {

    fun evaluate(
        forwardingEnabled: Boolean,
        smsForwardingEnabled: Boolean,
        licenseActive: Boolean,
        criticalThreat: Boolean,
        ruleVerified: Boolean,
        destinationReady: Boolean
    ): InboundDecision = when {
        !forwardingEnabled || !smsForwardingEnabled -> InboundDecision.Ignored
        !licenseActive -> InboundDecision.missed(MissedReason.NOT_ACTIVATED)
        criticalThreat -> InboundDecision.missed(MissedReason.SECURITY_THREAT)
        !ruleVerified || !destinationReady -> InboundDecision.missed(MissedReason.NOT_CONFIGURED)
        else -> InboundDecision.Forward
    }
}
