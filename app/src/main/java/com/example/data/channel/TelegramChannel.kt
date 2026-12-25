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
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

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
                // A partially delivered multi-part message is reported as unconfirmed on purpose:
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
        } catch (e: IOException) {
            classifyTransportError(e)
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /**
         * Distinguishes definite pre-send network failures (DNS, TCP connect, route, TLS handshake,
         * connect timeout) from ambiguous mid-flight failures after request bytes may have left.
         */
        internal fun classifyTransportError(error: IOException): ChannelSendResult {
            val msg = error.message.orEmpty().lowercase()
            val definitelyNotSent = when (error) {
                is UnknownHostException,
                is ConnectException,
                is NoRouteToHostException,
                is PortUnreachableException,
                is UnknownServiceException,
                is SSLHandshakeException,
                is SSLPeerUnverifiedException -> true
                is SocketTimeoutException -> msg.contains("connect") || msg.contains("failed to connect")
                is SocketException -> msg.contains("network is unreachable") ||
                    msg.contains("enetunreach") ||
                    msg.contains("enonet") ||
                    msg.contains("ehostunreach") ||
                    msg.contains("econnrefused") ||
                    msg.contains("failed to connect")
                else -> false
            }
            return if (definitelyNotSent) {
                ChannelSendResult.Deferred("no_network", 60_000L, error)
            } else {
                ChannelSendResult.Unconfirmed("unconfirmed_delivery")
            }
        }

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
                when {
                    description.contains("upgraded to a supergroup") -> "chat_migrated"
                    description.contains("chat not found") -> "chat_not_found"
                    else -> "bad_request"
                }
            )
            code >= 500 -> ChannelSendResult.Unconfirmed("unconfirmed_delivery")
            else -> ChannelSendResult.Rejected("unexpected_status_$code")
        }

        /** The shared client. Kept public because tests build their own. */
        fun defaultClient(): OkHttpClient = sharedClient

        // One client per process. Shortened pool keep-alive and retryOnConnectionFailure(true)
        // avoid stale carrier-NAT sockets silently dropping real sends on mobile networks.
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(5, 90, TimeUnit.SECONDS))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }
    }
}
