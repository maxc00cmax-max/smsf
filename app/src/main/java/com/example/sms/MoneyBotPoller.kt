package com.example.sms

import com.example.data.channel.TelegramBotUpdates
import org.json.JSONArray

/**
 * The loop behind the two buttons.
 *
 * Rules that keep this from ever costing a forward or leaking her numbers:
 * - it owns the bot's update offset, alone, so nothing else may call getUpdates for the same bot;
 * - the money surface belongs to one approved private chat. A bot can be bound to her and to a shop
 *   group at once, and being bound is not consent: every other chat gets a plain refusal and no
 *   numbers, and a confirmation is keyed by bot, chat and sender so it cannot be completed from
 *   anywhere else;
 * - it is given a transport and a state store, so the whole loop can be tested without a network;
 * - one reply per press.
 */
class MoneyBotPoller(
    private val transport: TelegramBotTransport,
    private val state: TelegramBotStateStore,
    private val totalsReply: suspend (direction: VfCashParser.Direction) -> String,
    private val resetBaseline: suspend (direction: VfCashParser.Direction) -> Unit,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val statusReply: suspend () -> String = { "التطبيق يعمل." }
) {

    /**
     * One bot, and every chat it is allowed to answer.
     *
     * Telegram keeps one offset per bot, so the chats travel together and the reply goes to the chat
     * the press came from. Only the [OwnerChat] may see money.
     */
    data class BotDestination(val token: String, val chatIds: Set<String>) {
        companion object {
            fun of(token: String, chatId: String): BotDestination =
                BotDestination(token = token, chatIds = setOf(chatId))
        }
    }

    /** [fetched] is false when the call itself failed; [conflict] marks HTTP 409 from Telegram. */
    data class PollResult(
        val handled: Int,
        val nextOffset: Long,
        val fetched: Boolean = true,
        val conflict: Boolean = false
    )

    /** One poll: fetch, save the offset, then act. Nothing is held in memory between polls. */
    suspend fun pollOnce(destination: BotDestination): PollResult {
        val offset = state.offset(destination.token)
        val reply = transport.fetchUpdates(destination.token, offset)
        val payload = reply.updates
        val batch = TelegramBotUpdates.parse(payload, destination.chatIds, offset)
        // Saved before the replies go out, on purpose, and the limit is stated rather than papered
        // over: a process death between here and a send can lose that one reply, and it can never
        // answer the same press twice. A missing total she can ask for again; a doubled one is worse.
        state.saveOffset(destination.token, batch.nextOffset)
        var handled = 0
        for (update in batch.updates) {
            val quickAction = MoneyBotRouter.route(update.text, null, nowMs())
            if (quickAction == MoneyBotRouter.Action.ShowStatus) {
                transport.sendStatusMessage(
                    token = destination.token,
                    chatId = update.chatId,
                    text = statusReply(),
                    ownerKeyboard = isOwnerChat(destination.token, update.chatId)
                )
                handled++
                continue
            }
            if (!isOwnerChat(destination.token, update.chatId)) {
                if (quickAction != MoneyBotRouter.Action.Ignored) {
                    transport.sendMessage(destination.token, update.chatId, REFUSAL, false)
                    handled++
                }
                continue
            }
            val pending = state.pendingReset(destination.token, update.chatId, update.senderId)
            when (val action = MoneyBotRouter.route(update.text, pending, nowMs())) {
                is MoneyBotRouter.Action.ShowTotal -> {
                    transport.sendMessage(
                        destination.token,
                        update.chatId,
                        totalsReply(action.direction),
                        true
                    )
                    handled++
                }

                is MoneyBotRouter.Action.AskResetConfirm -> {
                    state.savePendingReset(
                        destination.token,
                        update.chatId,
                        update.senderId,
                        MoneyBotRouter.PendingReset(action.direction, nowMs())
                    )
                    transport.sendMessage(
                        destination.token,
                        update.chatId,
                        "هتصفّر ${labelFor(action.direction)} من دلوقتي. ابعت «${MoneyBotRouter.LABEL_CONFIRM}» خلال دقيقة.",
                        false
                    )
                    handled++
                }

                is MoneyBotRouter.Action.Reset -> {
                    state.clearPendingReset(destination.token, update.chatId, update.senderId)
                    resetBaseline(action.direction)
                    transport.sendMessage(
                        destination.token,
                        update.chatId,
                        "تم التصفير. الحساب بيبدأ من جديد من دلوقتي، والرسائل القديمة زي ما هي.",
                        true
                    )
                    handled++
                }

                MoneyBotRouter.Action.ShowStatus -> Unit

                MoneyBotRouter.Action.Cancelled -> {
                    state.clearPendingReset(destination.token, update.chatId, update.senderId)
                    handled++
                }

                MoneyBotRouter.Action.Ignored -> Unit
            }
        }
        return PollResult(handled, batch.nextOffset, fetched = payload != null, conflict = reply.conflict)
    }

    /** Puts the buttons under her thumb in the one chat that may use them. */
    suspend fun greet(destination: BotDestination) {
        val owner = state.ownerChat(destination.token) ?: return
        if (owner.chatId !in destination.chatIds) return
        transport.sendMessage(destination.token, owner.chatId, GREETING, true)
    }

    private fun isOwnerChat(token: String, chatId: String): Boolean =
        state.ownerChat(token)?.chatId == chatId

    private fun labelFor(direction: VfCashParser.Direction): String =
        if (direction == VfCashParser.Direction.RECEIVED) "المستلم" else "المحوّل"

    companion object {
        const val GREETING = "البوت شغال. الأزرار تحت: اضغط «${MoneyBotRouter.LABEL_STATUS}» لتنشيط البوت أو معرفة حالة التطبيق في أي وقت."

        /**
         * Plain, and it carries no number of any kind: no amount, no count, no period. It only says
         * where the owner can approve the chat.
         */
        const val REFUSAL = "الأرقام دي بتتبعت في الشات الخاص بس. الشات ده مش متعتمد. " +
            "لو إنت صاحب الحساب، اعتمد الشات من إعدادات التطبيق."
    }
}

/** The one private chat the money commands belong to. Being bound to a bot is not this. */
data class OwnerChat(val chatId: String)

/** Result of one getUpdates call, keeping HTTP 409 conflicts distinct from transient network failures. */
data class UpdatesReply(val updates: JSONArray?, val conflict: Boolean = false)

/** The two network calls the loop needs, so tests can replace them. */
interface TelegramBotTransport {
    suspend fun getUpdates(token: String, offset: Long): JSONArray?

    suspend fun fetchUpdates(token: String, offset: Long): UpdatesReply =
        UpdatesReply(updates = getUpdates(token, offset), conflict = false)

    suspend fun sendMessage(token: String, chatId: String, text: String, withKeyboard: Boolean): Boolean

    suspend fun sendStatusMessage(
        token: String,
        chatId: String,
        text: String,
        ownerKeyboard: Boolean
    ): Boolean = sendMessage(token, chatId, text, ownerKeyboard)
}

/**
 * Offset, owner chat and the armed reset, written down so a restart continues instead of starting over.
 *
 * The armed reset is keyed by bot, chat and sender together: a confirmation is only good for the
 * person and the chat that asked for it.
 */
interface TelegramBotStateStore {
    fun offset(token: String): Long

    fun saveOffset(token: String, offset: Long)

    fun ownerChat(token: String): OwnerChat?

    /** Only a private chat can be approved. A group id is refused here, not later. */
    fun approveOwnerChat(token: String, chatId: String): Boolean

    /** Revoking takes effect on the next command, not the next launch. */
    fun clearOwnerChat(token: String)

    fun pendingReset(token: String, chatId: String, senderId: String): MoneyBotRouter.PendingReset?

    fun savePendingReset(
        token: String,
        chatId: String,
        senderId: String,
        pending: MoneyBotRouter.PendingReset
    )

    fun clearPendingReset(token: String, chatId: String, senderId: String)
}
