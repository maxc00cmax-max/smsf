package com.example.sms

/**
 * Whether a notification is a second copy of an SMS that already reached the queue.
 *
 * A match needs all four: the SMS source is on, the notification comes from the phone's default SMS
 * app, the app may read the inbox, and a native inbox row with the same sender and body exists.
 * The row then has to be queued for that same destination, because destinations are independent:
 * one bot may have the SMS and another may only have the notification.
 *
 * Pure on purpose. The listener cannot be exercised without a phone, but the decision can.
 */
internal object SmsMirrorPolicy {

    data class Context(
        val smsSourceReady: Boolean,
        val hasSmsReadPermission: Boolean,
        val isDefaultSmsPackage: Boolean,
        val identities: List<String>,
        val destinationIds: List<String>
    )

    fun canMirror(smsSourceReady: Boolean, hasSmsReadPermission: Boolean, isDefaultSmsPackage: Boolean): Boolean =
        smsSourceReady && hasSmsReadPermission && isDefaultSmsPackage

    /** The destinations that already hold this SMS, so the notification must not send a second copy. */
    suspend fun mirroredDestinations(
        context: Context,
        isQueued: suspend (identity: String, destinationId: String) -> Boolean
    ): Set<String> {
        if (!canMirror(context.smsSourceReady, context.hasSmsReadPermission, context.isDefaultSmsPackage)) {
            return emptySet()
        }
        if (context.identities.isEmpty()) return emptySet()
        return context.destinationIds.filterTo(mutableSetOf()) { destinationId ->
            context.identities.any { identity -> isQueued(identity, destinationId) }
        }
    }
}
