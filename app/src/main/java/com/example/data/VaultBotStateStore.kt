package com.example.data

import com.example.security.VaultStore
import com.example.sms.MoneyBotRouter
import com.example.sms.OwnerChat
import com.example.sms.TelegramBotStateStore
import com.example.sms.VfCashParser
import java.security.MessageDigest

/**
 * The poll loop's memory, in the encrypted vault.
 *
 * The offset, the approved money chat and an armed reset are written down, so a restart continues
 * where it stopped instead of replaying old presses or forgetting a confirmation. Every key is built
 * from a hash of the bot token, the chat and the sender, so no raw token, chat id or sender id
 * becomes a preference name, and one bot's state can never be read by another.
 */
class VaultBotStateStore(private val vault: VaultStore) : TelegramBotStateStore {

    override fun offset(token: String): Long =
        vault.getString(offsetKey(token))?.toLongOrNull() ?: 0L

    override fun saveOffset(token: String, offset: Long) {
        vault.putString(offsetKey(token), offset.toString())
        vault.flushWrites()
    }

    override fun ownerChat(token: String): OwnerChat? =
        vault.getString(ownerKey(token))?.takeIf { it.isNotBlank() }?.let { OwnerChat(it) }

    /**
     * Approving a chat is the explicit act that lets money commands run there. Only a private chat
     * qualifies: Telegram gives private chats a positive id and groups a negative one, so a group is
     * refused here rather than trusted to behave later.
     */
    override fun approveOwnerChat(token: String, chatId: String): Boolean {
        val id = chatId.trim()
        val numeric = id.toLongOrNull() ?: return false
        if (numeric <= 0L) return false
        vault.putString(ownerKey(token), id)
        vault.flushWrites()
        return true
    }

    override fun clearOwnerChat(token: String) {
        vault.remove(ownerKey(token))
        vault.flushWrites()
    }

    override fun pendingReset(token: String, chatId: String, senderId: String): MoneyBotRouter.PendingReset? {
        val raw = vault.getString(pendingKey(token, chatId, senderId)) ?: return null
        val direction = when (raw.substringBefore(':')) {
            MoneyDirection.RECEIVED -> VfCashParser.Direction.RECEIVED
            MoneyDirection.SENT -> VfCashParser.Direction.SENT
            else -> return null
        }
        val askedAt = raw.substringAfter(':', "").toLongOrNull() ?: return null
        return MoneyBotRouter.PendingReset(direction, askedAt)
    }

    override fun savePendingReset(
        token: String,
        chatId: String,
        senderId: String,
        pending: MoneyBotRouter.PendingReset
    ) {
        val direction = when (pending.direction) {
            VfCashParser.Direction.RECEIVED -> MoneyDirection.RECEIVED
            VfCashParser.Direction.SENT -> MoneyDirection.SENT
        }
        vault.putString(pendingKey(token, chatId, senderId), "$direction:${pending.askedAtMs}")
        vault.flushWrites()
    }

    override fun clearPendingReset(token: String, chatId: String, senderId: String) {
        vault.remove(pendingKey(token, chatId, senderId))
        vault.flushWrites()
    }

    private fun offsetKey(token: String) = "bot_offset_${hash(token)}"

    private fun ownerKey(token: String) = "bot_owner_${hash(token)}"

    private fun pendingKey(token: String, chatId: String, senderId: String) =
        "bot_pending_${hash(token)}_${hash(chatId)}_${hash(senderId)}"

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
}
