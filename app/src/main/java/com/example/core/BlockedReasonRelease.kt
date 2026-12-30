package com.example.core

/**
 * Every reason a row is held, and the event that clears it.
 *
 * A held row must never need a button, a restart or a new capture to move: the thing that blocked it
 * going away is what releases it. This is the matrix, in one place, so a new reason cannot be added
 * without the event that frees it.
 */
object BlockedReasonRelease {

    enum class Event {
        NETWORK_RETURNED,
        FORWARDING_ON,
        CONFIG_SAVED,
        PERMISSION_GRANTED,
        SIM_PRESENT,
        NONE
    }

    /** Reason code to the event that clears it. A reason missing here is a reason with no way out. */
    val matrix: Map<String, Event> = mapOf(
        "no_network" to Event.NETWORK_RETURNED,
        "no_network_vpn" to Event.NETWORK_RETURNED,
        "network_timeout" to Event.NETWORK_RETURNED,
        "network_tls" to Event.NETWORK_RETURNED,
        "network_error" to Event.NETWORK_RETURNED,
        "telegram_unavailable" to Event.NETWORK_RETURNED,
        "rate_limited" to Event.NETWORK_RETURNED,
        "unconfirmed_delivery" to Event.NETWORK_RETURNED,
        "unconfirmed_delivery_vpn" to Event.NETWORK_RETURNED,
        "forwarding_off" to Event.FORWARDING_ON,
        "destination_unavailable" to Event.CONFIG_SAVED,
        "not_connected" to Event.CONFIG_SAVED,
        "token_rejected" to Event.CONFIG_SAVED,
        "bot_blocked" to Event.CONFIG_SAVED,
        "bot_not_in_chat" to Event.CONFIG_SAVED,
        "chat_not_found" to Event.CONFIG_SAVED,
        "chat_migrated" to Event.CONFIG_SAVED,
        "sms_filter_blank" to Event.CONFIG_SAVED,
        "notif_filter_impossible" to Event.CONFIG_SAVED,
        "both_sources_off" to Event.CONFIG_SAVED,
        "pool_exhausted" to Event.CONFIG_SAVED,
        "sms_permission_missing" to Event.PERMISSION_GRANTED,
        "sim_unavailable" to Event.SIM_PRESENT,
        "invalid_target_phone" to Event.CONFIG_SAVED,
        // A captured notification held because nothing could receive it. It moves the moment the
        // shop saves a destination that can.
        "no_destination" to Event.CONFIG_SAVED,
        "destination_muted" to Event.CONFIG_SAVED,
        // No destination's filter matched. Saving a destination or its filter is the way out.
        "no_matching_destination" to Event.CONFIG_SAVED,
        // Capture switched back on: anything held for that reason moves.
        "capture_off" to Event.CONFIG_SAVED
    )

    /** The reasons released by an event, as codes the stored reason may start with. */
    fun reasonsFor(event: Event): Set<String> =
        matrix.filterValues { it == event }.keys

    fun eventFor(reason: String): Event {
        val code = reason.substringBefore(':').trim()
        return matrix[code] ?: Event.NONE
    }

    /** True when a stored reason is one this event clears. */
    fun clears(event: Event, storedReason: String): Boolean {
        if (event == Event.NONE) return false
        val code = storedReason.substringBefore(':').trim()
        return matrix[code] == event
    }

    /** Every reason in the app must be in the matrix; the test reads this. */
    fun unmapped(reasons: Collection<String>): List<String> =
        reasons.filter { it.substringBefore(':').trim() !in matrix }
}
