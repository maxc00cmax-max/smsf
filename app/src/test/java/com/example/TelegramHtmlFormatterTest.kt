package com.example

import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.TelegramChannel
import com.example.data.channel.TelegramCredentials
import com.example.data.channel.TelegramHtmlFormatter
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TelegramHtmlFormatterTest {

    private fun readRequestBody(body: RequestBody?): String {
        if (body == null) return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

    private fun fakeClient(handler: (JSONObject) -> Pair<Int, String>): OkHttpClient {
        val interceptor = Interceptor { chain ->
            val json = JSONObject(readRequestBody(chain.request().body))
            val (code, rawBody) = handler(json)
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code in 200..299) "OK" else "ERR")
                .body(rawBody.toResponseBody("application/json; charset=utf-8".toMediaType()))
                .build()
        }
        return OkHttpClient.Builder().addInterceptor(interceptor).build()
    }

    private fun sampleItem(body: String, id: Long = 10L) = SmsDispatchEntity(
        id = id,
        dedupeHash = "sms:test:$id",
        originalSender = "VF-Cash",
        messageBody = body,
        matchedSection = "VF-Cash",
        destinationId = "tg:1",
        targetPhone = "",
        subscriptionId = 1,
        createdAtMs = 1_700_000_000_000L
    )

    @Test
    fun `wraps ascii arabic-indic and persian numbers including plus and separators`() {
        val input = "تحويل 1,500.50 جنيه من +201012345678 أو ٠١٠٩٨٧٦٥٤٣٢ أو ۰۱۲۳۴۵۶۷۸۹ الساعة 14:05"
        val formatted = TelegramHtmlFormatter.formatWithCopyableNumbers(input)
        assertTrue(formatted.contains("<code>1,500.50</code>"))
        assertTrue(formatted.contains("<code>+201012345678</code>"))
        assertTrue(formatted.contains("<code>٠١٠٩٨٧٦٥٤٣٢</code>"))
        assertTrue(formatted.contains("<code>۰۱۲۳۴۵۶۷۸۹</code>"))
        assertTrue(formatted.contains("<code>14:05</code>"))
    }

    @Test
    fun `wraps digits glued to labels and keeps trailing punctuation outside code tags`() {
        val input = "رمز العملية TXN123456. المبلغ EGP500, والهاتف 010-1234-5678!"
        val formatted = TelegramHtmlFormatter.formatWithCopyableNumbers(input)
        assertEquals(
            "رمز العملية TXN<code>123456</code>. المبلغ EGP<code>500</code>, والهاتف <code>010-1234-5678</code>!",
            formatted
        )
    }

    @Test
    fun `escapes html special characters safely`() {
        val input = "تنبيه <عاجل> & رقم 1234 > 999"
        val formatted = TelegramHtmlFormatter.formatWithCopyableNumbers(input)
        assertEquals(
            "تنبيه &lt;عاجل&gt; &amp; رقم <code>1234</code> &gt; <code>999</code>",
            formatted
        )
    }

    @Test
    fun `preserves urls untouched while formatting numbers outside urls`() {
        val input = "رابط https://example.com/pay/98765?id=12&ok=1 والمبلغ 250 جنيه."
        val formatted = TelegramHtmlFormatter.formatWithCopyableNumbers(input)
        assertTrue(formatted.contains("https://example.com/pay/98765?id=12&amp;ok=1"))
        assertTrue(formatted.contains("<code>250</code>"))
        assertFalse(formatted.contains("<code>98765</code>"))
        assertFalse(formatted.contains("<code>12</code>"))
    }

    @Test
    fun `skips header footer and divider lines`() {
        val input = listOf(
            "🟡 #42 | SMS | VF-Cash",
            "01012345678",
            "تم استلام 500 جنيه",
            "(مرجع: #42 · 14/11 22:13)",
            "⬜⬜⬜⬜⬜⬜"
        ).joinToString("\n")
        val lines = TelegramHtmlFormatter.formatWithCopyableNumbers(input).split("\n")
        assertEquals("🟡 #42 | SMS | VF-Cash", lines[0])
        assertEquals("<code>01012345678</code>", lines[1])
        assertEquals("تم استلام <code>500</code> جنيه", lines[2])
        assertEquals("(مرجع: #42 · 14/11 22:13)", lines[3])
        assertEquals("⬜⬜⬜⬜⬜⬜", lines[4])
    }

    @Test
    fun `channel formatMessage remains plain text and send uses html parse mode`() = runBlocking {
        val captured = mutableListOf<JSONObject>()
        val channel = TelegramChannel(
            credentials = TelegramCredentials(botToken = "123:abc", chatId = "999"),
            httpClient = fakeClient { json ->
                captured += json
                200 to """{"ok":true,"result":{"message_id":1}}"""
            }
        )
        val item = sampleItem("تم تحويل 500 جنيه إلى 01012345678")
        val plain = channel.formatMessage(item)
        assertFalse(plain.contains("<code>"))
        assertTrue(plain.contains("تم تحويل 500 جنيه"))

        val result = channel.send(item)
        assertEquals(ChannelSendResult.Accepted, result)
        assertEquals(1, captured.size)
        assertEquals("HTML", captured[0].optString("parse_mode"))
        assertTrue(captured[0].getString("text").contains("<code>500</code>"))
        assertTrue(captured[0].getString("text").contains("<code>01012345678</code>"))
    }

    @Test
    fun `channel retries once as plain text on telegram parse entity error`() = runBlocking {
        val captured = mutableListOf<JSONObject>()
        val channel = TelegramChannel(
            credentials = TelegramCredentials(botToken = "123:abc", chatId = "999"),
            httpClient = fakeClient { json ->
                captured += json
                if (captured.size == 1) {
                    400 to """{"ok":false,"description":"Bad Request: can't parse entities: unsupported start tag"}"""
                } else {
                    200 to """{"ok":true,"result":{"message_id":2}}"""
                }
            }
        )
        val result = channel.send(sampleItem("تم استلام 1500 جنيه"))
        assertEquals(ChannelSendResult.Accepted, result)
        assertEquals(2, captured.size)
        assertEquals("HTML", captured[0].optString("parse_mode"))
        assertFalse(captured[1].has("parse_mode"))
        assertFalse(captured[1].getString("text").contains("<code>"))
    }

    @Test
    fun `channel falls back to plain text when html exceeds telegram hard limit`() = runBlocking {
        val captured = mutableListOf<JSONObject>()
        val channel = TelegramChannel(
            credentials = TelegramCredentials(botToken = "123:abc", chatId = "999"),
            httpClient = fakeClient { json ->
                captured += json
                200 to """{"ok":true,"result":{"message_id":3}}"""
            }
        )
        // Repeating "1 " many times stays under MessageChunker.TELEGRAM_LIMIT (4000) while wrapping
        // each digit in <code>1</code> (14 chars) pushes HTML far above 4096 chars.
        val body = "1 ".repeat(1500).trim()
        assertTrue(body.length < 4000)
        val result = channel.send(sampleItem(body))
        assertEquals(ChannelSendResult.Accepted, result)
        assertEquals(1, captured.size)
        assertFalse(captured[0].has("parse_mode"))
        assertFalse(captured[0].getString("text").contains("<code>"))
    }
}
