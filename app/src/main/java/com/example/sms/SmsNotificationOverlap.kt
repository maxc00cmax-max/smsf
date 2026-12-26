package com.example.sms

import java.util.Locale

/** Time limits the search, but only an exact normalized sender/body pair can match. */
internal object SmsNotificationOverlap {
    const val WINDOW_MS = 120_000L
    private val spaces = com.example.core.TextPatterns.WHITESPACE
    private val bidi = Regex("[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val separators = setOf(':', '：', '\n')

    fun matches(sender: String, smsBody: String, title: String, preview: String): Boolean {
        val envelopeSender = normalize(sender)
        val envelopeBody = normalize(smsBody)
        if (envelopeSender.isBlank() || envelopeBody.isBlank()) return false
        if (normalize(title) == envelopeSender && normalize(preview) == envelopeBody) return true
        return preview.withIndex().any { (index, char) ->
            char in separators && normalize(preview.substring(0, index)) == envelopeSender &&
                normalize(preview.substring(index + 1)) == envelopeBody
        }
    }

    private fun normalize(value: String): String = bidi.replace(value, "")
        .replace(spaces, " ").trim().lowercase(Locale.ROOT)
}
