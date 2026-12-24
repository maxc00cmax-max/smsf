package com.example.data.channel

import com.example.sms.MoneyBotRouter
import com.example.sms.TelegramBotTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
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

    override suspend fun getUpdates(token: String, offset: Long): JSONArray? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.telegram.org/bot$token/getUpdates" +
                "?timeout=$LONG_POLL_SECONDS&limit=$PAGE_LIMIT&offset=$offset" +
                "&allowed_updates=%5B%22message%22%5D"
            val request = Request.Builder().url(url).get().build()
            httpClient.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(text) }.getOrNull() ?: return@use null
                if (!json.optBoolean("ok", false)) return@use null
                json.optJSONArray("result")
            }
        }.getOrNull()
    }

    override suspend fun sendMessage(
        token: String,
        chatId: String,
        text: String,
        withKeyboard: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("chat_id", chatId)
                .put("text", text)
                .put("disable_web_page_preview", true)
            if (withKeyboard) payload.put("reply_markup", keyboard())
            val request = Request.Builder()
                .url("https://api.telegram.org/bot$token/sendMessage")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(request).execute().use { response ->
                val json = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrNull()
                response.isSuccessful && json?.optBoolean("ok", false) == true
            }
        }.getOrDefault(false)
    }

    /** The four buttons, always in the same place: totals first, then the two resets. */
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

    companion object {
        /** Telegram holds the poll open this long; the read timeout below must exceed it. */
        const val LONG_POLL_SECONDS = 50L
        private const val PAGE_LIMIT = 20
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(LONG_POLL_SECONDS + 15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
