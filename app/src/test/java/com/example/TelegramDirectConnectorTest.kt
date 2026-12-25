package com.example

import com.example.data.channel.TelegramDirectConnector
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The shapes Telegram returns, pinned without a network.
 *
 * Robolectric is used here only because the parsers read org.json, which the plain JVM stub does
 * not implement; the code under test is the same code the app runs.
 *
 * The SDK is pinned to 34 on purpose. Robolectric would otherwise pick the app's target SDK, and
 * Android SDK 36 needs Java 21 to build its sandbox, while the CI unit-test job runs Java 17. What
 * is under test is JSON parsing, which does not differ between 34 and 36.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelegramDirectConnectorTest {

    @Test
    fun `getMe gives the bot username`() {
        val body = JSONObject("""{"ok":true,"result":{"id":123,"is_bot":true,"username":"hisn_shop_bot"}}""")
        assertEquals("hisn_shop_bot", TelegramDirectConnector.parseBotUsername(body))
    }

    @Test
    fun `a getMe without a username gives null rather than a blank name`() {
        assertNull(TelegramDirectConnector.parseBotUsername(JSONObject("""{"ok":true,"result":{}}""")))
        assertNull(TelegramDirectConnector.parseBotUsername(JSONObject("""{}""")))
    }

    @Test
    fun `one chat that wrote twice appears once, with its newest text`() {
        val body = JSONObject(
            """
            {"ok":true,"result":[
              {"update_id":1,"message":{"message_id":10,"text":"السلام عليكم",
                "chat":{"id":555,"type":"private","first_name":"أحمد"}}},
              {"update_id":2,"message":{"message_id":11,"text":"طلب جديد",
                "chat":{"id":555,"type":"private","first_name":"أحمد"}}}
            ]}
            """.trimIndent()
        )
        val chats = TelegramDirectConnector.parseChats(body)
        assertEquals(1, chats.size)
        assertEquals("555", chats[0].chatId)
        assertEquals("أحمد", chats[0].title)
        assertEquals("طلب جديد", chats[0].lastText)
        assertEquals("private", chats[0].type)
    }

    @Test
    fun `a group keeps its title and a channel its own`() {
        val body = JSONObject(
            """
            {"ok":true,"result":[
              {"update_id":1,"message":{"message_id":1,"text":"x","chat":{"id":-1001,"type":"supergroup","title":"متجر الفرع"}}},
              {"update_id":2,"message":{"message_id":2,"text":"y","chat":{"id":-1002,"type":"channel","title":"قناة الطلبات"}}}
            ]}
            """.trimIndent()
        )
        val chats = TelegramDirectConnector.parseChats(body)
        assertEquals(2, chats.size)
        assertEquals("متجر الفرع", chats[0].title)
        assertEquals("قناة الطلبات", chats[1].title)
    }

    @Test
    fun `no updates means no chats, which is what tells her to press Start`() {
        assertTrue(TelegramDirectConnector.parseChats(JSONObject("""{"ok":true,"result":[]}""")).isEmpty())
        assertTrue(TelegramDirectConnector.parseChats(JSONObject("""{}""")).isEmpty())
    }

    @Test
    fun `an update with no chat is skipped instead of producing a broken destination`() {
        val body = JSONObject(
            """
            {"ok":true,"result":[
              {"update_id":1},
              {"update_id":2,"edited_message":{"text":"x"}},
              {"update_id":3,"message":{"text":"no chat here"}}
            ]}
            """.trimIndent()
        )
        assertTrue(TelegramDirectConnector.parseChats(body).isEmpty())
    }

    @Test
    fun `channel posts and newly added group memberships are discovered`() {
        val body = JSONObject(
            """
            {"ok":true,"result":[
              {"update_id":1,"channel_post":{"message_id":9,"text":"إشعار قناة","chat":{"id":-10077,"type":"channel","title":"قناة المحل"}}},
              {"update_id":2,"my_chat_member":{"chat":{"id":-10088,"type":"supergroup","title":"مجموعة الإدارة"},"new_chat_member":{"status":"administrator"}}},
              {"update_id":3,"my_chat_member":{"chat":{"id":-10099,"type":"group","title":"مجموعة محذوفة"},"new_chat_member":{"status":"left"}}},
              {"update_id":4,"my_chat_member":{"chat":{"id":-10100,"type":"group","title":"مجموعة مطرودة"},"new_chat_member":{"status":"kicked"}}}
            ]}
            """.trimIndent()
        )
        val chats = TelegramDirectConnector.parseChats(body)
        assertEquals(2, chats.size)
        assertEquals("-10077", chats[0].chatId)
        assertEquals("قناة المحل", chats[0].title)
        assertEquals("-10088", chats[1].chatId)
        assertEquals("مجموعة الإدارة", chats[1].title)
        assertEquals("تمت إضافة البوت", chats[1].lastText)
    }
}
