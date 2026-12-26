package com.example.sms

/**
 * Which send failures are worth another attempt on their own.
 *
 * A rejected send used to be final: the row went to FAILED, the automatic drain only takes PENDING and
 * RETRY_SCHEDULED rows, and the only thing left that could move it was the repair button. That is
 * exactly what she described - "it only arrives when I press repair" - and it turned a moment's
 * condition into a lost message.
 *
 * The split is by cause, not by convenience:
 *  - transient: nothing about the message is wrong, the moment was. The destination was not readable
 *    yet, Telegram answered with a body it would accept a second later, or the answer was a generic
 *    bad request. These get the same bounded ladder as a network failure.
 *  - permanent: the message itself cannot be delivered to this destination (no chat, no number, no
 *    text, a migrated group, a blocked bot). Retrying those only burns attempts and hides the reason.
 */
object RetryPolicy {

    private val TRANSIENT = setOf(
        "destination_unavailable",
        "not_connected",
        "api_ok_false",
        "bad_request",
        "partial_delivery",
        "rate_limited",
        "telegram_unavailable",
        "no_network",
        "network_timeout",
        "network_tls",
        "network_error",
        "unconfirmed_delivery"
    )

    private val PERMANENT = setOf(
        "invalid_target_phone",
        "empty_text",
        "chat_not_found",
        "chat_migrated",
        "bot_blocked",
        "token_rejected",
        "bot_not_in_chat",
        "sim_unavailable"
    )

    /** True when the same send can succeed later without her doing anything. */
    fun isTransient(reason: String): Boolean {
        val code = reason.substringBefore(':').trim()
        if (code in PERMANENT) return false
        if (code in TRANSIENT) return true
        // An HTTP status we did not name is a server-side answer, not a bad message: try again.
        if (code.startsWith("unexpected_status_")) return true
        if (code.startsWith("api_ok_false")) return true
        return false
    }
}
