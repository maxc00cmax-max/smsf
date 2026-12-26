package com.example.data.channel

/**
 * Where the Bot API is reached from.
 *
 * The direct host is the default. A relay is a base URL that forwards the same paths to Telegram,
 * for a network where api.telegram.org itself does not answer - the request goes to the relay, and
 * the relay talks to Telegram. It is tried first when it is set, so a shop whose carrier blocks the
 * direct host still sends; the direct host stays in the list as the fallback.
 */
object TelegramEndpoint {

    const val DIRECT = "https://api.telegram.org"

    /** Trims what she types and rejects anything that is not an https base URL. */
    fun normalizeRelay(raw: String?): String? {
        val text = raw.orEmpty().trim().trimEnd('/')
        if (text.isEmpty()) return null
        if (!text.startsWith("https://", ignoreCase = true)) return null
        if (text.length <= "https://".length) return null
        return text
    }

    fun baseUrls(relayBaseUrl: String?): List<String> {
        val relay = normalizeRelay(relayBaseUrl)
        return if (relay == null) listOf(DIRECT) else listOf(relay, DIRECT).distinct()
    }

    fun sendUrl(base: String, botToken: String): String = "$base/bot$botToken/sendMessage"

    fun probeUrl(base: String, botToken: String): String = "$base/bot$botToken/getMe"
}
