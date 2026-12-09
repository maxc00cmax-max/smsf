package com.example

import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.TelegramChannel
import com.example.data.channel.TelegramCredentials
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The Telegram send path, driven through a stubbed HTTP layer: no network, no Firebase.
 *
 * What matters here is the mapping from Telegram's answer to what the queue does next.
 * A wrong mapping either loses a payment message (treating a temporary problem as final)
 * or spams a dead channel forever (treating a dead token as temporary).
 */
class TelegramChannelDispatchTest {

    private val credentials = TelegramCredentials(
        botToken = "123456:unit-test-token",
        chatId = "-1001234567890",
        chatType = "supergroup",
        chatTitle = "متجر التجربة"
    )

    private fun smsItem(body: String = "تم استلام 250 جنيه من 01012345678") = SmsDispatchEntity(
        originalSender = "VF-Cash",
        matchedSection = "VF-Cash",
        messageBody = body,
        targetPhone = "01012345678",
        subscriptionId = 1,
        dedupeHash = "hash-1"
    )

    /** Answers every request with the given status, or fails with an IOException. */
    private class StubHttp(private val responses: List<Pair<Int, String>>, private val failure: IOException? = null) {
        val bodies = mutableListOf<String>()
        private var call = 0

        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val buffer = Buffer()
                chain.request().body?.writeTo(buffer)
                bodies.add(buffer.readUtf8())
                failure?.let { throw it }
                val (code, payload) = responses[minOf(call, responses.lastIndex)]
                call++
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("stub")
                    .body(payload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
    }

    private fun send(
        http: StubHttp,
        creds: TelegramCredentials = credentials,
        item: SmsDispatchEntity = smsItem()
    ): ChannelSendResult = runBlocking { TelegramChannel(creds, http.client).send(item) }

    /** Pulls the "text" value out of the request body without pulling in a JSON library. */
    private fun jsonTextField(raw: String): String {
        val marker = "\"text\":\""
        val start = raw.indexOf(marker)
        if (start < 0) return ""
        val from = start + marker.length
        val end = raw.indexOf('"', from)
        if (end < 0) return raw.substring(from)
        return raw.substring(from, end)
            .replace("\\n", "\n")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }

    private val okBody = """{"ok":true,"result":{"message_id":42}}"""

    @Test
    fun `a successful send posts the section header and the body to the configured chat`() {
        val http = StubHttp(listOf(200 to okBody))
        assertEquals(ChannelSendResult.Accepted, send(http))

        assertEquals(1, http.bodies.size)
        val payload = http.bodies.first()
        assertTrue(payload, payload.contains("\"chat_id\":\"-1001234567890\""))
        assertTrue(payload, payload.contains("[VF-Cash | VF-Cash]"))
        assertTrue(payload, payload.contains("تم استلام 250 جنيه من 01012345678"))
    }

    @Test
    fun `a rate limit waits exactly as long as telegram asks`() {
        val http = StubHttp(listOf(429 to """{"ok":false,"parameters":{"retry_after":7}}"""))
        val retry = send(http) as ChannelSendResult.Retry
        assertEquals("rate_limited", retry.reason)
        assertEquals(7_000L, retry.delayMs)
    }

    @Test
    fun `a rate limit without a retry hint falls back to five seconds`() {
        val retry = send(StubHttp(listOf(429 to """{"ok":false}"""))) as ChannelSendResult.Retry
        assertEquals(5_000L, retry.delayMs)
    }

    @Test
    fun `a rejected token stops the channel`() {
        assertEquals(
            ChannelSendResult.CredentialInvalid("token_rejected"),
            send(StubHttp(listOf(401 to """{"ok":false,"description":"Unauthorized"}""")))
        )
    }

    @Test
    fun `a blocked bot and a bot removed from the chat are told apart`() {
        assertEquals(
            ChannelSendResult.CredentialInvalid("bot_blocked"),
            send(StubHttp(listOf(403 to """{"ok":false,"description":"Forbidden: bot was blocked by the user"}""")))
        )
        assertEquals(
            ChannelSendResult.CredentialInvalid("bot_not_in_chat"),
            send(StubHttp(listOf(403 to """{"ok":false,"description":"Forbidden: bot is not a member of the chat"}""")))
        )
    }

    @Test
    fun `a missing chat is rejected while other bad requests stay generic`() {
        assertEquals(
            ChannelSendResult.Rejected("chat_not_found"),
            send(StubHttp(listOf(400 to """{"ok":false,"description":"Bad Request: chat not found"}""")))
        )
        assertEquals(
            ChannelSendResult.Rejected("bad_request"),
            send(StubHttp(listOf(400 to """{"ok":false,"description":"Bad Request: message text is empty"}""")))
        )
    }

    @Test
    fun `telegram being down defers without spending the retry ladder`() {
        val deferred = send(StubHttp(listOf(502 to ""))) as ChannelSendResult.Deferred
        assertEquals("telegram_unavailable", deferred.reason)
        assertEquals(30_000L, deferred.delayMs)
    }

    @Test
    fun `an unexpected status is rejected rather than retried forever`() {
        assertEquals(
            ChannelSendResult.Rejected("unexpected_status_418"),
            send(StubHttp(listOf(418 to """{"ok":false}""")))
        )
    }

    @Test
    fun `no network defers and keeps the cause`() {
        val deferred = send(StubHttp(listOf(200 to okBody), failure = IOException("no route to host")))
            as ChannelSendResult.Deferred
        assertEquals("no_network", deferred.reason)
        assertEquals(60_000L, deferred.delayMs)
        assertTrue(deferred.cause is IOException)
    }

    @Test
    fun `missing credentials never touch the network`() {
        val http = StubHttp(listOf(200 to okBody))
        assertEquals(
            ChannelSendResult.CredentialInvalid("not_connected"),
            send(http, creds = credentials.copy(chatId = ""))
        )
        assertTrue(http.bodies.isEmpty())
    }

    @Test
    fun `an empty message is rejected without a request`() {
        val http = StubHttp(listOf(200 to okBody))
        assertEquals(ChannelSendResult.Rejected("empty_text"), send(http, item = smsItem(body = "   ")))
        assertTrue(http.bodies.isEmpty())
    }

    @Test
    fun `a long message is split into several sends that all fit the limit`() {
        val http = StubHttp(listOf(200 to okBody))
        val long = (1..400).joinToString("\n") { "سطر $it " + "x".repeat(40) }
        assertEquals(ChannelSendResult.Accepted, send(http, item = smsItem(body = long)))

        assertTrue("expected several chunks, got ${http.bodies.size}", http.bodies.size > 1)
        for (raw in http.bodies) {
            val text = jsonTextField(raw)
            assertTrue("chunk of ${text.length} chars exceeds the limit", text.length <= 4000)
        }
        val sent = http.bodies.joinToString("") { jsonTextField(it) }
        assertTrue(sent.contains("سطر 1 "))
        assertTrue(sent.contains("سطر 400 "))
    }

    @Test
    fun `a failure after the first chunk is reported as partial so it is not resent`() {
        val http = StubHttp(listOf(200 to okBody, 500 to ""))
        val long = (1..400).joinToString("\n") { "سطر $it " + "x".repeat(40) }
        assertEquals(ChannelSendResult.Rejected("partial_delivery"), send(http, item = smsItem(body = long)))
    }
}
