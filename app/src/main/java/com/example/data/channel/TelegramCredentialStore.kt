package com.example.data.channel

import com.example.security.KeystoreVault

/**
 * Caches the Telegram bot token and destination chat on the device.
 *
 * The token is written through KeystoreVault, which encrypts every value with a
 * hardware-backed AES-GCM key, so it is not readable as plaintext from the prefs file.
 * The server stays the store of record: this cache exists so forwarding keeps working
 * when the backend is unreachable, and it is refreshed on every app open.
 */
class TelegramCredentialStore(private val vault: KeystoreVault) {

    fun save(credentials: TelegramCredentials) {
        vault.putString(KEY_TOKEN, credentials.botToken)
        vault.putString(KEY_CHAT_ID, credentials.chatId)
        vault.putString(KEY_CHAT_TYPE, credentials.chatType)
        vault.putString(KEY_CHAT_TITLE, credentials.chatTitle)
        vault.putString(KEY_BOT_USERNAME, credentials.botUsername)
        vault.putLong(KEY_FETCHED_AT, credentials.fetchedAtMs)
    }

    fun load(): TelegramCredentials? {
        val token = vault.getString(KEY_TOKEN).orEmpty()
        val chatId = vault.getString(KEY_CHAT_ID).orEmpty()
        if (token.isBlank() || chatId.isBlank()) return null
        return TelegramCredentials(
            botToken = token,
            chatId = chatId,
            chatType = vault.getString(KEY_CHAT_TYPE).orEmpty(),
            chatTitle = vault.getString(KEY_CHAT_TITLE).orEmpty(),
            botUsername = vault.getString(KEY_BOT_USERNAME).orEmpty(),
            fetchedAtMs = vault.getLong(KEY_FETCHED_AT, 0L)
        )
    }

    fun isConnected(): Boolean = load()?.isComplete == true

    fun destinationLabel(): String = load()?.destinationLabel().orEmpty()

    fun botUsername(): String = vault.getString(KEY_BOT_USERNAME).orEmpty()

    fun fetchedAtMs(): Long = vault.getLong(KEY_FETCHED_AT, 0L)

    /** Drops the cached token after the channel reported it invalid. */
    fun clear() {
        vault.remove(KEY_TOKEN)
        vault.remove(KEY_CHAT_ID)
        vault.remove(KEY_CHAT_TYPE)
        vault.remove(KEY_CHAT_TITLE)
        vault.remove(KEY_FETCHED_AT)
    }

    private companion object {
        const val KEY_TOKEN = "tg_bot_token"
        const val KEY_CHAT_ID = "tg_chat_id"
        const val KEY_CHAT_TYPE = "tg_chat_type"
        const val KEY_CHAT_TITLE = "tg_chat_title"
        const val KEY_BOT_USERNAME = "tg_bot_username"
        const val KEY_FETCHED_AT = "tg_fetched_at"
    }
}
