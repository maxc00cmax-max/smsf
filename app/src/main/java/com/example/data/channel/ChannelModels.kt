package com.example.data.channel

/**
 * Delivery channels. The dispatch path is identical for all of them: one queue row per
 * inbound message per channel, same dedupe, same retry policy, same log.
 */
object DispatchChannelNames {
    const val SMS = "SMS"
    const val TELEGRAM = "TELEGRAM"

    fun all(): List<String> = listOf(SMS, TELEGRAM)
}

/** Result of one send attempt, mapped by the dispatcher onto queue state. */
sealed interface ChannelSendResult {
    /** The channel took the message. For SMS the carrier callback still decides DELIVERED. */
    data object Accepted : ChannelSendResult

    /** A real send failure worth a bounded retry (the existing 30s..10m ladder). */
    data class Retry(
        val reason: String,
        val delayMs: Long = 0L,
        val cause: Throwable? = null
    ) : ChannelSendResult

    /**
     * Nothing is wrong with the message, the environment is (no internet, Telegram down).
     * These do not consume the retry ladder and are retried on a long horizon.
     */
    data class Deferred(
        val reason: String,
        val delayMs: Long,
        val cause: Throwable? = null
    ) : ChannelSendResult

    /** Delivery may have happened; retrying could send a second copy. */
    data class Unconfirmed(val reason: String) : ChannelSendResult

    /** The message itself cannot be delivered (bad chat id, empty text). Terminal. */
    data class Rejected(val reason: String) : ChannelSendResult

    /** The stored credential no longer works: bot removed, token revoked, blocked. */
    data class CredentialInvalid(val reason: String) : ChannelSendResult
}

interface DispatchChannel {
    val name: String
    suspend fun send(item: com.example.data.SmsDispatchEntity): ChannelSendResult
}

/** Telegram destination and bot, as fetched from the server and cached in the vault. */
data class TelegramCredentials(
    val botToken: String,
    val chatId: String,
    val chatType: String = "",
    val chatTitle: String = "",
    val botUsername: String = "",
    val fetchedAtMs: Long = 0L
) {
    val isComplete: Boolean
        get() = botToken.isNotBlank() && chatId.isNotBlank()

    /** Shown in the shop UI: a group or channel is a different exposure than a private chat. */
    fun destinationLabel(): String = when {
        chatTitle.isNotBlank() -> chatTitle
        chatType == "private" -> "محادثة خاصة"
        chatType == "group" || chatType == "supergroup" -> "مجموعة"
        chatType == "channel" -> "قناة"
        else -> chatId
    }
}

/**
 * Splits a message for a channel with a hard length limit (Telegram: 4096).
 * Prefers newline boundaries and never splits a surrogate pair.
 */
object MessageChunker {
    const val TELEGRAM_LIMIT = 4000

    fun split(text: String, limit: Int = TELEGRAM_LIMIT): List<String> {
        if (text.isEmpty()) return emptyList()
        val max = limit.coerceIn(1, TELEGRAM_LIMIT)
        val chunks = ArrayList<String>()
        var cursor = 0
        while (cursor < text.length) {
            var end = minOf(cursor + max, text.length)
            if (end < text.length) {
                val lastNewline = text.lastIndexOf('\n', end - 1)
                if (lastNewline > cursor + max / 2) {
                    end = lastNewline + 1
                } else {
                    val code = text[end - 1].code
                    if (code in 0xD800..0xDBFF) end -= 1
                }
            }
            if (end <= cursor) end = minOf(cursor + max, text.length)
            chunks.add(text.substring(cursor, end))
            cursor = end
        }
        return chunks
    }
}
