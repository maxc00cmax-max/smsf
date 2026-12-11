package com.example.sms

import com.example.data.channel.TelegramBotUpdates
import org.json.JSONArray

/**
 * The loop behind the two buttons.
 *
 * Design rules that keep this from ever costing a forward:
 * - it owns the bot's update offset, alone, so nothing else may call getUpdates for the same bot;
 * - the offset is saved before an update is acted on, so a process death mid-reply neither repeats a
 *   press nor loses one;
 * - it is given a transport and a state store, so the whole loop can be tested without a network;
 * - it answers only the chats the bot is bound to, in the chat the press came from, one reply per press.
 */
class MoneyBotPoller(
    private val transport: TelegramBotTransport,
    private val state: TelegramBotStateStore,
    private val totalsReply: suspend (direction: VfCashParser.Direction) -> String,
    private val resetBaseline: suspend (direction: VfCashParser.Direction) -> Unit,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    /**
     * One bot, and every chat it is allowed to answer.
     *
     * A single bot can serve the owner and a shop group at once, and Telegram keeps one offset per
     * bot: two loops on the same token would starve each other, so the chats travel together and the
     * reply goes to the chat the press came from.
     */
    data class BotDestination(val token: String, val chatIds: Set<String>) {
        companion object {
            fun of(token: String, chatId: String): BotDestination =
                BotDestination(token = token, chatIds = setOf(chatId))
        }
    }

    /** [fetched] is false when the call itself failed, so the caller can back off instead of spinning. */
    data class PollResult(val handled: Int, val nextOffset: Long, val fetched: Boolean = true)

    /** One poll: fetch, save the offset, then act. Nothing is held in memory between polls. */
    suspend fun pollOnce(destination: BotDestination): PollResult {
        val offset = state.offset(destination.token)
        val payload = transport.getUpdates(destination.token, offset)
        val batch = TelegramBotUpdates.parse(payload, destination.chatIds, offset)
        // Saved first, on purpose: a crash after this point can drop a reply but never repeats a press.
        state.saveOffset(destination.token, batch.nextOffset)
        var handled = 0
        for (update in batch.updates) {
            val action = MoneyBotRouter.route(update.text, state.pendingReset(destination.token), nowMs())
            when (action) {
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
                    state.clearPendingReset(destination.token)
                    resetBaseline(action.direction)
                    transport.sendMessage(
                        destination.token,
                        update.chatId,
                        "تم التصفير. الحساب بيبدأ من جديد من دلوقتي، والرسائل القديمة زي ما هي.",
                        true
                    )
                    handled++
                }

                MoneyBotRouter.Action.Cancelled -> {
                    state.clearPendingReset(destination.token)
                    handled++
                }

                MoneyBotRouter.Action.Ignored -> Unit
            }
        }
        return PollResult(handled, batch.nextOffset, fetched = payload != null)
    }

    /** Puts the buttons under her thumb, once per chat when the bot first connects. */
    suspend fun greet(destination: BotDestination) {
        for (chatId in destination.chatIds) {
            transport.sendMessage(destination.token, chatId, GREETING, true)
        }
    }

    private fun labelFor(direction: VfCashParser.Direction): String =
        if (direction == VfCashParser.Direction.RECEIVED) "المستلم" else "المحوّل"

    companion object {
        const val GREETING = "البوت شغال. الأزرار تحت: اضغط على اللي تحبه وأنا أرد بالأرقام."
    }
}

/** The two network calls the loop needs, so tests can replace them. */
interface TelegramBotTransport {
    suspend fun getUpdates(token: String, offset: Long): JSONArray?

    suspend fun sendMessage(token: String, chatId: String, text: String, withKeyboard: Boolean): Boolean
}

/** Offset and the armed reset, written down so a restart continues instead of starting over. */
interface TelegramBotStateStore {
    fun offset(token: String): Long

    fun saveOffset(token: String, offset: Long)

    fun pendingReset(token: String): MoneyBotRouter.PendingReset?

    fun savePendingReset(token: String, pending: MoneyBotRouter.PendingReset)

    fun clearPendingReset(token: String)
}
