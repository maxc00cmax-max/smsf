package com.example.data

import com.example.security.VaultStore
import com.example.sms.MoneyBotRouter
import com.example.sms.TelegramBotStateStore
import com.example.sms.VfCashParser
import java.security.MessageDigest

/**
 * The poll loop's memory, in the encrypted vault.
 *
 * The offset and the armed reset are written down, so a restart continues where it stopped instead of
 * replaying old presses or forgetting a confirmation. Keys are derived from the bot token's hash, so a
 * raw token is never used as a preference name.
 */
class VaultBotStateStore(private val vault: VaultStore) : TelegramBotStateStore {

    override fun offset(token: String): Long =
        vault.getString(offsetKey(token))?.toLongOrNull() ?: 0L

    override fun saveOffset(token: String, offset: Long) {
        vault.putString(offsetKey(token), offset.toString())
        vault.flushWrites()
    }

    override fun pendingReset(token: String): MoneyBotRouter.PendingReset? {
        val raw = vault.getString(pendingKey(token)) ?: return null
        val direction = when (raw.substringBefore(':')) {
            MoneyDirection.RECEIVED -> VfCashParser.Direction.RECEIVED
            MoneyDirection.SENT -> VfCashParser.Direction.SENT
            else -> return null
        }
        val askedAt = raw.substringAfter(':', "").toLongOrNull() ?: return null
        return MoneyBotRouter.PendingReset(direction, askedAt)
    }

    override fun savePendingReset(token: String, pending: MoneyBotRouter.PendingReset) {
        val direction = when (pending.direction) {
            VfCashParser.Direction.RECEIVED -> MoneyDirection.RECEIVED
            VfCashParser.Direction.SENT -> MoneyDirection.SENT
        }
        vault.putString(pendingKey(token), "$direction:${pending.askedAtMs}")
        vault.flushWrites()
    }

    override fun clearPendingReset(token: String) {
        vault.remove(pendingKey(token))
        vault.flushWrites()
    }

    private fun offsetKey(token: String) = "bot_offset_${hash(token)}"

    private fun pendingKey(token: String) = "bot_pending_reset_${hash(token)}"

    private fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
}
