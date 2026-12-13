package com.example.sms

/**
 * Decides whether a send she triggers by hand may actually send.
 *
 * Round nine found that three buttons sent outside the licence gate: "send it again" in the log,
 * the Telegram test, and the SIM test. Each reset a row and called the dispatcher directly, so none
 * of them passed through the service that stops when the licence is not live. The rest of the app
 * refuses to send without a live licence; these are the same rule applied to the buttons.
 *
 * A test send needs only a live licence: she tests the channel before switching forwarding on, and
 * that order is deliberate. A retry needs forwarding on as well, because a retry is a real message.
 */
object ManualSendPolicy {

    enum class Action {
        /** Allowed: reset the row and let it send. */
        SEND,

        /** The licence is not live: nothing sends, and she is told why. */
        REFUSE_NOT_LICENSED,

        /** Forwarding is switched off by her or by the safety write: nothing sends. */
        REFUSE_FORWARDING_OFF
    }

    fun retry(licenceActive: Boolean, forwardingEnabled: Boolean): Action = when {
        !licenceActive -> Action.REFUSE_NOT_LICENSED
        !forwardingEnabled -> Action.REFUSE_FORWARDING_OFF
        else -> Action.SEND
    }

    fun testSend(licenceActive: Boolean): Action =
        if (licenceActive) Action.SEND else Action.REFUSE_NOT_LICENSED
}
