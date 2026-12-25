package com.example

import com.example.data.channel.TelegramDirectConnector
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The ungated build talks to api.telegram.org with no server in between, so this is the whole
 * connection path: prove the token, find the chat, prove it again with a real message.
 *
 * The network is replaced by an OkHttp interceptor that answers with Telegram's own reply shapes,
 * so every branch she can hit is exercised without a bot, a token, or a network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelegramDirectConnectorNetworkTest {

    private val calls = ArrayList<String>()

    private val token = "123456789:" + "A".repeat(30)

    private fun connector(replies: Map<String, Pair<Int, String>>): TelegramDirectConnector {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            calls.add(path)
            val method = path.substringAfterLast('/')
            val reply = replies[method] ?: (404 to """{"ok":false,"description":"unexpected call $method"}""")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(reply.first)
                .message("stub")
                .body(reply.second.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        return TelegramDirectConnector(client)
    }

    private val meOk = 200 to """{"ok":true,"result":{"id":1,"is_bot":true,"username":"hisn_shop_bot"}}"""

    @Test
    fun aTokenThatIsNotABotFatherTokenIsRefusedBeforeAnyCall() {
        val outcome = runBlocking { connector(emptyMap()).connect("not-a-token") }
        assertTrue(outcome is TelegramDirectConnector.Outcome.Failed)
        assertTrue((outcome as TelegramDirectConnector.Outcome.Failed).message.contains("BotFather"))
        assertTrue("nothing is sent to Telegram for a token that cannot be one", calls.isEmpty())
    }

    @Test
    fun aRejectedTokenIsReportedAsARejectedToken() {
        val outcome = runBlocking {
            connector(mapOf("getMe" to (401 to """{"ok":false,"description":"Unauthorized"}"""))).connect(token)
        }
        assertTrue(outcome is TelegramDirectConnector.Outcome.Failed)
        assertTrue((outcome as TelegramDirectConnector.Outcome.Failed).message.contains("غير صالح"))
    }

    @Test
    fun aBotNobodyHasStartedIsToldPlainlyToPressStart() {
        val outcome = runBlocking {
            connector(
                mapOf(
                    "getMe" to meOk,
                    "getUpdates" to (200 to """{"ok":true,"result":[]}""")
                )
            ).connect(token)
        }
        assertTrue(outcome is TelegramDirectConnector.Outcome.Failed)
        assertTrue((outcome as TelegramDirectConnector.Outcome.Failed).message.contains("Start"))
    }

    @Test
    fun severalChatsComeBackAsAChoiceInsteadOfAGuess() {
        val outcome = runBlocking {
            connector(
                mapOf(
                    "getMe" to meOk,
                    "getUpdates" to (
                        200 to
                            """{"ok":true,"result":[
                            {"update_id":1,"message":{"text":"a","chat":{"id":11,"type":"private","first_name":"أحمد"}}},
                            {"update_id":2,"message":{"text":"b","chat":{"id":22,"type":"group","title":"المتجر"}}}
                            ]}"""
                        )
                )
            ).connect(token)
        }
        assertTrue(outcome is TelegramDirectConnector.Outcome.NeedsSelection)
        val candidates = (outcome as TelegramDirectConnector.Outcome.NeedsSelection).candidates
        assertEquals(2, candidates.size)
        assertFalse("nothing is sent before she picks", calls.contains("/bot$token/sendMessage"))
    }

    @Test
    fun oneChatIsProvedWithARealMessageBeforeAnythingIsSaved() {
        val outcome = runBlocking {
            connector(
                mapOf(
                    "getMe" to meOk,
                    "getUpdates" to (
                        200 to
                            """{"ok":true,"result":[
                            {"update_id":1,"message":{"text":"طلب جديد","chat":{"id":555,"type":"private","first_name":"أحمد"}}}
                            ]}"""
                        ),
                    "sendMessage" to (200 to """{"ok":true,"result":{"message_id":7}}""")
                )
            ).connect(token)
        }
        assertTrue(outcome is TelegramDirectConnector.Outcome.Connected)
        val credentials = (outcome as TelegramDirectConnector.Outcome.Connected).credentials
        assertEquals("555", credentials.chatId)
        assertEquals("private", credentials.chatType)
        assertEquals("أحمد", credentials.chatTitle)
        assertEquals("hisn_shop_bot", credentials.botUsername)
        assertTrue("the test message really goes out", calls.contains("/bot$token/sendMessage"))
    }

    @Test
    fun aFailedTestSendIsNeverReportedAsConnected() {
        val outcome = runBlocking {
            connector(
                mapOf(
                    "getMe" to meOk,
                    "getUpdates" to (
                        200 to
                            """{"ok":true,"result":[
                            {"update_id":1,"message":{"text":"a","chat":{"id":555,"type":"private","first_name":"أحمد"}}}
                            ]}"""
                        ),
                    "sendMessage" to (
                        403 to """{"ok":false,"description":"Forbidden: bot was blocked by the user"}"""
                        )
                )
            ).connect(token)
        }
        assertTrue(outcome is TelegramDirectConnector.Outcome.Failed)
        val message = (outcome as TelegramDirectConnector.Outcome.Failed).message
        assertTrue(message.contains("محظور"))
        assertFalse("a blocked bot is not a bad token", message.contains("غير صالح"))
    }

    @Test
    fun aChatChosenFromThePickerSkipsTheLookupAndSendsThere() {
        val outcome = runBlocking {
            connector(
                mapOf(
                    "getMe" to meOk,
                    "sendMessage" to (200 to """{"ok":true,"result":{"message_id":8}}""")
                )
            ).connect(token, "777")
        }
        assertTrue(outcome is TelegramDirectConnector.Outcome.Connected)
        assertEquals("777", (outcome as TelegramDirectConnector.Outcome.Connected).credentials.chatId)
        assertFalse("the picker already told us the chat", calls.contains("/bot$token/getUpdates"))
    }

    @Test
    fun anUnreadableReplyIsReportedInsteadOfCrashing() {
        val outcome = runBlocking {
            connector(
                mapOf(
                    "getMe" to meOk,
                    "getUpdates" to (200 to """{"ok":true,"result":[{"update_id":1}]}""")
                )
            ).connect(token)
        }
        assertTrue(outcome is TelegramDirectConnector.Outcome.Failed)
    }

    @Test
    fun aWebhookConflictExplainsTheFixPlainly() {
        val outcome = runBlocking {
            connector(
                mapOf(
                    "getMe" to meOk,
                    "getUpdates" to (409 to """{"ok":false,"description":"Conflict: can't use getUpdates method while webhook is active"}""")
                )
            ).connect(token)
        }
        assertTrue(outcome is TelegramDirectConnector.Outcome.Failed)
        assertTrue((outcome as TelegramDirectConnector.Outcome.Failed).message.contains("Webhook"))
    }
}
