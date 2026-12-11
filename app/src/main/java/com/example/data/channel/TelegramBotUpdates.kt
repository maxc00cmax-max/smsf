package com.example.data.channel

import org.json.JSONArray

/**
 * The bot's inbox, read from a getUpdates payload.
 *
 * Only text messages that come from the chat this destination is bound to are ever acted on: a press
 * in one chat must never answer with another chat's numbers. The update id is kept so the same press
 * delivered twice is answered once.
 */
object TelegramBotUpdates {

    data class Update(val updateId: Long, val chatId: String, val senderId: String, val text: String)

    data class Batch(val updates: List<Update>, val nextOffset: Long)

    /**
     * @param allowedChatIds the chats this destination may answer. An empty set means none: a
     * destination that has not been bound yet must not answer anyone.
     */
    fun parse(json: JSONArray?, allowedChatIds: Set<String>, lastOffset: Long): Batch {
        if (json == null) return Batch(emptyList(), lastOffset)
        val updates = mutableListOf<Update>()
        var highest = lastOffset - 1
        for (i in 0 until json.length()) {
            val item = json.optJSONObject(i) ?: continue
            val updateId = item.optLong("update_id", -1L)
            // Telegram's offset is the first update id it should return, so an update whose id equals
            // the stored offset is new, not old. Skipping it dropped the very next press.
            if (updateId < lastOffset) continue
            if (updateId > highest) highest = updateId
            val message = item.optJSONObject("message") ?: continue
            val chatId = message.optJSONObject("chat")?.optString("id").orEmpty()
            val senderId = message.optJSONObject("from")?.optString("id").orEmpty()
            val text = message.optString("text").orEmpty()
            if (chatId.isBlank() || text.isBlank()) continue
            if (chatId !in allowedChatIds) continue
            updates += Update(updateId, chatId, senderId, text)
        }
        // The offset moves past everything that arrived, including updates this destination ignored,
        // or Telegram would serve them again forever.
        val next = if (highest >= lastOffset) highest + 1 else lastOffset
        return Batch(updates, next)
    }
}
