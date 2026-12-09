package com.example

import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.MessageChunker
import com.example.data.channel.TelegramChannel
import com.example.data.channel.TelegramCredentials
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Telegram send policy: how an answer from Telegram turns into what the queue does next.
 *
 * A wrong mapping either loses a payment message (treating a temporary problem as final) or
 * keeps a dead channel busy forever (treating a dead token as temporary).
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

    private fun classify(
        code: Int,
        ok: Boolean = false,
        description: String = "",
        retryAfter: Int? = null
    ): ChannelSendResult = TelegramChannel.classifyResponse(code, ok, description, retryAfter)

    @Test
    fun `a 2xx with ok is accepted`() {
        assertEquals(ChannelSendResult.Accepted, classify(200, ok = true))
        assertEquals(ChannelSendResult.Accepted, classify(201, ok = true))
    }

    @Test
    fun `a 200 without the ok flag is not accepted`() {
        assertTrue(classify(200, ok = false) is ChannelSendResult.Rejected)
    }

    @Test
    fun `a rate limit waits exactly as long as telegram asks`() {
        val retry = classify(429, description = "Too Many Requests", retryAfter = 7) as ChannelSendResult.Retry
        assertEquals("rate_limited", retry.reason)
        assertEquals(7_000L, retry.delayMs)
    }

    @Test
    fun `a rate limit without a retry hint falls back to five seconds`() {
        val retry = classify(429, retryAfter = null) as ChannelSendResult.Retry
        assertEquals(5_000L, retry.delayMs)
        val nonsense = classify(429, retryAfter = 0) as ChannelSendResult.Retry
        assertEquals("a zero hint still waits one second", 1_000L, nonsense.delayMs)
    }

    @Test
    fun `a rejected token stops the channel`() {
        assertEquals(ChannelSendResult.CredentialInvalid("token_rejected"), classify(401))
    }

    @Test
    fun `a blocked bot and a bot removed from the chat are told apart`() {
        assertEquals(
            ChannelSendResult.CredentialInvalid("bot_blocked"),
            classify(403, description = "forbidden: bot was blocked by the user")
        )
        assertEquals(
            ChannelSendResult.CredentialInvalid("bot_not_in_chat"),
            classify(403, description = "forbidden: bot is not a member of the chat")
        )
    }

    @Test
    fun `a missing chat is rejected while other bad requests stay generic`() {
        assertEquals(
            ChannelSendResult.Rejected("chat_not_found"),
            classify(400, description = "bad request: chat not found")
        )
        assertEquals(
            ChannelSendResult.Rejected("bad_request"),
            classify(400, description = "bad request: message text is empty")
        )
    }

    @Test
    fun `telegram being down defers without spending the retry ladder`() {
        val deferred = classify(502) as ChannelSendResult.Deferred
        assertEquals("telegram_unavailable", deferred.reason)
        assertEquals(30_000L, deferred.delayMs)
    }

    @Test
    fun `an unexpected status is rejected rather than retried forever`() {
        assertEquals(ChannelSendResult.Rejected("unexpected_status_418"), classify(418))
    }

    @Test
    fun `missing credentials never reach the network`() = runBlocking {
        val result = TelegramChannel(credentials.copy(chatId = "")).send(smsItem())
        assertEquals(ChannelSendResult.CredentialInvalid("not_connected"), result)
    }

    @Test
    fun `an empty message is rejected before any request`() = runBlocking {
        val result = TelegramChannel(credentials).send(smsItem(body = "   "))
        assertEquals(ChannelSendResult.Rejected("empty_text"), result)
    }

    @Test
    fun `a long message is split into chunks that all fit the limit and keep the content`() {
        val body = (1..400).joinToString("\n") { "سطر $it " + "x".repeat(40) }
        val chunks = MessageChunker.split("[$body]")

        assertTrue("expected several chunks, got ${chunks.size}", chunks.size > 1)
        chunks.forEach { assertTrue("chunk of ${it.length} chars exceeds the limit", it.length <= MessageChunker.TELEGRAM_LIMIT) }
        val joined = chunks.joinToString("")
        assertTrue(joined.contains("سطر 1 "))
        assertTrue(joined.contains("سطر 400 "))
    }
}
