package com.example.data

import java.security.MessageDigest

/**
 * One identity per event, so the same event cannot become two messages.
 *
 * The queue used to dedupe on whatever each capture route happened to have at hand: the SMS route
 * used the provider row, the notification route used a hash of the app and the text. One incoming SMS
 * seen by both routes therefore carried two different keys and could go out twice, and a retry could
 * re-send a row whose twin had already been delivered.
 *
 * The key is content, not a clock: the same sender and the same text is the same event. The window
 * is what keeps two genuinely separate identical messages (a bank posting the same line twice in a
 * morning) from being collapsed for ever.
 */
object DispatchIdentity {

    /** How long two identical bodies to the same destination count as one event. */
    const val WINDOW_MS = 5L * 60L * 1000L

    fun smsKey(sender: String, body: String): String = "sms:${hash("sms|${normalize(sender)}|${normalize(body)}")}"

    fun notificationKey(packageName: String, label: String, body: String): String =
        "notif:${hash("notif|$packageName|$label|${normalize(body)}")}"

    /** Body-only key: what the send-time guard compares, because both routes carry the same text. */
    fun bodyKey(body: String): String = hash("body|${normalize(body)}")

    private fun normalize(text: String): String =
        text.lowercase().replace(com.example.core.TextPatterns.WHITESPACE, " ").trim()

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
