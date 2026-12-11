package com.example

import com.example.data.channel.TelegramBotUpdates
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the bot is allowed to act on. The two failures that matter: answering a press that came from
 * another chat, and serving the same press twice because the offset did not move.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelegramBotUpdatesTest {

    private fun payload(vararg items: String): JSONArray = JSONArray("[${items.joinToString(",")}]")

    private fun message(updateId: Long, chatId: String, text: String): String =
        """{"update_id":$updateId,"message":{"chat":{"id":"$chatId"},"text":"$text"}}"""

    @Test
    fun `a press from the bound chat is returned and the offset moves past it`() {
        val batch = TelegramBotUpdates.parse(
            payload(message(10, "555", "إجمالي المستلم"), message(11, "555", "إجمالي المحوّل")),
            allowedChatIds = setOf("555"),
            lastOffset = 0
        )
        assertEquals(2, batch.updates.size)
        assertEquals("إجمالي المستلم", batch.updates[0].text)
        assertEquals(12L, batch.nextOffset)
    }

    @Test
    fun `a press from another chat is ignored but still advances the offset`() {
        val batch = TelegramBotUpdates.parse(
            payload(message(20, "999", "إجمالي المستلم")),
            allowedChatIds = setOf("555"),
            lastOffset = 0
        )
        assertTrue(batch.updates.isEmpty())
        assertEquals(21L, batch.nextOffset)
    }

    @Test
    fun `an update already past the offset is not served again`() {
        val batch = TelegramBotUpdates.parse(
            payload(message(10, "555", "إجمالي المستلم")),
            allowedChatIds = setOf("555"),
            lastOffset = 11
        )
        assertTrue(batch.updates.isEmpty())
        assertEquals(11L, batch.nextOffset)
    }

    @Test
    fun `a destination with no bound chat answers nobody`() {
        val batch = TelegramBotUpdates.parse(
            payload(message(30, "555", "إجمالي المستلم")),
            allowedChatIds = emptySet(),
            lastOffset = 0
        )
        assertTrue(batch.updates.isEmpty())
    }

    @Test
    fun `non-text updates and malformed entries are skipped without losing the offset`() {
        val json = JSONArray(
            "[" + """{"update_id":40,"message":{"chat":{"id":"555"},"photo":[{"file_id":"x"}]}},""" +
                """{"update_id":41},""" +
                """{"update_id":42,"message":{"chat":{"id":"555"},"text":"تأكيد"}}""" + "]"
        )
        val batch = TelegramBotUpdates.parse(json, allowedChatIds = setOf("555"), lastOffset = 0)
        assertEquals(1, batch.updates.size)
        assertEquals("تأكيد", batch.updates[0].text)
        assertEquals(43L, batch.nextOffset)
    }

    @Test
    fun `an empty payload keeps the offset where it was`() {
        val batch = TelegramBotUpdates.parse(JSONArray(), allowedChatIds = setOf("555"), lastOffset = 7)
        assertTrue(batch.updates.isEmpty())
        assertEquals(7L, batch.nextOffset)
    }
}
