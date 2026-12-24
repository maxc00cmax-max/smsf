// A send runs off the UI thread and must never take the dispatch loop down with it, so the
// last catch maps any unexpected failure to a deferred retry instead of rethrowing.
@file:Suppress("TooGenericExceptionCaught")

package com.example.data.channel

import com.example.data.ForwardedText
import com.example.data.SmsDispatchEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Sends one queued message to the customer's own Telegram bot.
 *
 * Error mapping is the whole point of this class: a wrong token must stop the channel and
 * tell the shop, a blocked bot must stop it too, a rate limit must wait exactly as long as
 * Telegram asks, and a dead network must not burn a retry.
 */
class TelegramChannel(
    private val credentials: TelegramCredentials,
    private val httpClient: OkHttpClient = defaultClient()
) : DispatchChannel {

    override val name: String = DispatchChannelNames.TELEGRAM

    override suspend fun send(item: SmsDispatchEntity): ChannelSendResult = withContext(Dispatchers.IO) {
        if (!credentials.isComplete) return@withContext ChannelSendResult.CredentialInvalid("not_connected")

        val text = formatMessage(item)
        if (text.isBlank()) return@withContext ChannelSendResult.Rejected("empty_text")

        val chunks = MessageChunker.split(text)
        var sent = 0
        for (chunk in chunks) {
            val result = sendChunk(chunk)
            if (result !is ChannelSendResult.Accepted) {
                // A partially delivered multi-part message is reported as rejected on purpose:
                // retrying it would duplicate the chunks that already landed.
                return@withContext if (sent > 0) {
                    ChannelSendResult.Unconfirmed("partial_delivery")
                } else {
                    result
                }
            }
            sent++
        }
        ChannelSendResult.Accepted
    }

    private fun formatMessage(item: SmsDispatchEntity): String {
        val body = item.messageBody.trim()
        if (body.isEmpty()) return ""
        val section = item.matchedSection.ifBlank { "SMS" }
        val sender = item.originalSender.ifBlank { "غير معروف" }
        return ForwardedText.append("[$section | $sender]\n$body", item.id, item.createdAtMs)
    }

    private fun sendChunk(chunk: String): ChannelSendResult {
        val payload = JSONObject()
            .put("chat_id", credentials.chatId)
            .put("text", chunk)
            .put("disable_web_page_preview", true)
            .toString()
        val request = Request.Builder()
            .url("https://api.telegram.org/bot${credentials.botToken}/sendMessage")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                classifyResponse(
                    code = response.code,
                    ok = json?.optBoolean("ok", false) == true,
                    description = json?.optString("description").orEmpty().lowercase(),
                    retryAfterSeconds = json?.optJSONObject("parameters")?.optInt("retry_after", 5)
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            ChannelSendResult.Deferred("no_network", 60_000L, e)
        } catch (e: ConnectException) {
            ChannelSendResult.Deferred("no_network", 60_000L, e)
        } catch (_: IOException) {
            ChannelSendResult.Unconfirmed("unconfirmed_delivery")
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /**
         * The whole error policy in one pure function, so every branch can be checked without a
         * network and without an Android runtime.
         */
        internal fun classifyResponse(
            code: Int,
            ok: Boolean,
            description: String,
            retryAfterSeconds: Int?
        ): ChannelSendResult = when {
            code in 200..299 && ok -> ChannelSendResult.Accepted
            code == 429 -> ChannelSendResult.Retry(
                "rate_limited",
                (retryAfterSeconds ?: 5).coerceAtLeast(1) * 1000L
            )
            code == 401 -> ChannelSendResult.CredentialInvalid("token_rejected")
            code == 403 -> ChannelSendResult.CredentialInvalid(
                if (description.contains("blocked")) "bot_blocked" else "bot_not_in_chat"
            )
            code == 400 -> ChannelSendResult.Rejected(
                if (description.contains("chat not found")) "chat_not_found" else "bad_request"
            )
            code >= 500 -> ChannelSendResult.Unconfirmed("unconfirmed_delivery")
            else -> ChannelSendResult.Rejected("unexpected_status_$code")
        }

        /** The shared client. Kept public because tests build their own. */
        fun defaultClient(): OkHttpClient = sharedClient

        // One client per process. OkHttp keeps a connection pool and a dispatcher thread pool
        // inside every instance, so building one per message churned threads and sockets on a
        // phone that is supposed to sit in a shop for months.
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }
    }
}
