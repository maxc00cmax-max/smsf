package com.example.data.channel

import com.example.sms.MoneyBotRouter
import com.example.sms.TelegramBotTransport
import com.example.sms.UpdatesReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The two Telegram calls the button loop needs, and nothing else.
 *
 * getUpdates is long-polled: Telegram holds the request open for up to [LONG_POLL_SECONDS] and answers
 * the moment she taps, which is fewer requests and less battery than asking on a timer. The read
 * timeout is deliberately longer than the server-side timeout, or every poll would fail at the moment
 * Telegram was about to answer.
 *
 * The keyboard is a reply keyboard, so it stays under her thumb and a press arrives as ordinary text
 * that the router already understands.
 */
class TelegramBotHttpTransport(
    private val httpClient: OkHttpClient = defaultClient()
) : TelegramBotTransport {

    override suspend fun getUpdates(token: String, offset: Long): JSONArray? =
        fetchUpdates(token, offset).updates

    override suspend fun fetchUpdates(token: String, offset: Long): UpdatesReply = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.telegram.org/bot$token/getUpdates" +
                "?timeout=$LONG_POLL_SECONDS&limit=$PAGE_LIMIT&offset=$offset" +
                "&allowed_updates=%5B%22message%22%5D"
            val request = Request.Builder().url(url).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 409) return@use UpdatesReply(null, conflict = true)
                val text = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return@use UpdatesReply(null)
                if (!json.optBoolean("ok", false)) return@use UpdatesReply(null)
                UpdatesReply(json.optJSONArray("result"))
            }
        }.getOrDefault(UpdatesReply(null))
    }

    override suspend fun sendMessage(
        token: String,
        chatId: String,
        text: String,
        withKeyboard: Boolean
    ): Boolean = sendWithMarkup(
        token = token,
        chatId = chatId,
        text = text,
        replyMarkup = if (withKeyboard) keyboard() else null
    )

    override suspend fun sendStatusMessage(
        token: String,
        chatId: String,
        text: String,
        ownerKeyboard: Boolean
    ): Boolean = sendWithMarkup(
        token = token,
        chatId = chatId,
        text = text,
        replyMarkup = if (ownerKeyboard) keyboard() else statusOnlyKeyboard()
    )

    private suspend fun sendWithMarkup(
        token: String,
        chatId: String,
        text: String,
        replyMarkup: JSONObject?
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("chat_id", chatId)
                .put("text", text)
                .put("disable_web_page_preview", true)
            if (replyMarkup != null) payload.put("reply_markup", replyMarkup)
            val request = Request.Builder()
                .url("https://api.telegram.org/bot$token/sendMessage")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            val client = if (httpClient === sharedClient) sendClient else httpClient
            client.newCall(request).execute().use { response ->
                val json = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrNull()
                response.isSuccessful && json?.optBoolean("ok", false) == true
            }
        }.getOrDefault(false)
    }

    /** Full keyboard for the approved owner chat: totals, resets, and the wake/status button. */
    fun keyboard(): JSONObject {
        fun button(label: String) = JSONObject().put("text", label)
        return JSONObject()
            .put(
                "keyboard",
                JSONArray()
                    .put(JSONArray().put(button(MoneyBotRouter.LABEL_RECEIVED)).put(button(MoneyBotRouter.LABEL_SENT)))
                    .put(
                        JSONArray().put(button(MoneyBotRouter.LABEL_RESET_RECEIVED))
                            .put(button(MoneyBotRouter.LABEL_RESET_SENT))
                    )
                    .put(JSONArray().put(button(MoneyBotRouter.LABEL_STATUS)))
            )
            .put("resize_keyboard", true)
    }

    /** Safe keyboard for non-owner chats/groups: only the wake/status button, never money buttons. */
    fun statusOnlyKeyboard(): JSONObject {
        val button = JSONObject().put("text", MoneyBotRouter.LABEL_STATUS)
        return JSONObject()
            .put("keyboard", JSONArray().put(JSONArray().put(button)))
            .put("resize_keyboard", true)
    }

    companion object {
        /** Telegram holds the poll open this long; the read timeout below must exceed it. */
        const val LONG_POLL_SECONDS = 50L
        private const val PAGE_LIMIT = 20
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /** Drops pooled keep-alive sockets immediately after a network or VPN switch. */
        fun evictConnections() {
            runCatching { sharedClient.connectionPool.evictAll() }
        }

        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectionPool(ConnectionPool(3, 45, TimeUnit.SECONDS))
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(LONG_POLL_SECONDS + 20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                // Long polling is a deliberate wait; the whole-call bound sits above it.
                .callTimeout(LONG_POLL_SECONDS + 40L, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }

        /** Derived client for sendMessage so a stalled send never blocks for 70-90s. */
        internal val sendClient: OkHttpClient by lazy {
            sharedClient.newBuilder()
                .readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        internal fun defaultClient(): OkHttpClient = sharedClient
    }
}
