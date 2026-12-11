package com.example.data

import com.example.sms.TelegramBotStateStore

/**
 * The one place the app approves a chat for money commands.
 *
 * Approval is hers, from the app, per bot: it cannot be granted from a bot command, so a group that
 * can message the bot cannot approve itself. The private-id rule lives in the state store, so there is
 * one rule and not two, and this class only adds the destination-level checks around it.
 */
class MoneyChatApproval(private val store: TelegramBotStateStore) {

    sealed class Outcome {
        data class Approved(val chatId: String) : Outcome()

        data class Revoked(val chatId: String) : Outcome()

        data class Refused(val reason: String) : Outcome()
    }

    fun approvedChatId(destination: DispatchDestination): String? {
        if (destination.kind != DestinationKind.TELEGRAM) return null
        val owner = store.ownerChat(destination.botToken) ?: return null
        return owner.chatId.takeIf { it == destination.chatId }
    }

    fun approve(destination: DispatchDestination): Outcome {
        if (destination.kind != DestinationKind.TELEGRAM) return Outcome.Refused(NOT_TELEGRAM)
        if (destination.botToken.isBlank() || destination.chatId.isBlank()) return Outcome.Refused(INCOMPLETE)
        if (!store.approveOwnerChat(destination.botToken, destination.chatId)) {
            return Outcome.Refused(NOT_PRIVATE)
        }
        return Outcome.Approved(destination.chatId)
    }

    fun revoke(destination: DispatchDestination): Outcome {
        if (destination.kind != DestinationKind.TELEGRAM) return Outcome.Refused(NOT_TELEGRAM)
        val had = store.ownerChat(destination.botToken) != null
        store.clearOwnerChat(destination.botToken)
        return if (had) Outcome.Revoked(destination.chatId) else Outcome.Refused(NOTHING_APPROVED)
    }

    companion object {
        const val NOT_TELEGRAM = "اعتماد شات الأرقام للبوت بس"
        const val INCOMPLETE = "البوت أو الشات ناقص"
        const val NOT_PRIVATE = "الشات ده جروب. الأرقام بتتبعت في الشات الخاص بس"
        const val NOTHING_APPROVED = "مفيش شات معتمد للأرقام على البوت ده"
    }
}
