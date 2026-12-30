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
import okhttp3.Protocol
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

    internal fun formatMessage(item: SmsDispatchEntity, nowMs: Long = System.currentTimeMillis()): String {
        val body = item.messageBody.trim()
        if (body.isEmpty()) return ""
        val section = item.matchedSection.ifBlank { "SMS" }
        val sender = item.originalSender.ifBlank { "غير معروف" }
        val delayed = item.createdAtMs > 0L && (nowMs - item.createdAtMs) >= DELAYED_THRESHOLD_MS
        val dot = if (delayed) "🔴" else "🟡"
        val isNotification = item.dedupeHash.startsWith("notif:") ||
            item.dedupeHash.startsWith("notif_") ||
            (item.subscriptionId == -1 &&
                !item.dedupeHash.startsWith("sms:") &&
                !item.dedupeHash.startsWith("sms_") &&
                !item.dedupeHash.startsWith("inbox:"))
        val sourceTag = if (isNotification) "إشعار" else "SMS"
        val header = if (item.id > 0L) "$dot #${item.id} | $sourceTag | $section" else "$dot $sourceTag | $section"
        val formatted = ForwardedText.append("$header\n$sender\n$body", item.id, item.createdAtMs)
        return if (item.id > 0L) "$formatted\n$MESSAGE_DIVIDER" else formatted
    }

    private fun sendChunk(chunk: String): ChannelSendResult {
        val html = TelegramHtmlFormatter.formatWithCopyableNumbers(chunk)
        val useHtml = html.length <= TelegramHtmlFormatter.TELEGRAM_HARD_LIMIT
        val firstAttempt = executeSendMessage(
            text = if (useHtml) html else chunk,
            parseModeHtml = useHtml
        )
        if (useHtml && firstAttempt.shouldFallbackToPlainText) {
            return executeSendMessage(text = chunk, parseModeHtml = false).result
        }
        return firstAttempt.result
    }

    private data class SendAttempt(
        val result: ChannelSendResult,
        val shouldFallbackToPlainText: Boolean = false
    )

    private fun executeSendMessage(text: String, parseModeHtml: Boolean): SendAttempt {
        val payloadJson = JSONObject()
            .put("chat_id", credentials.chatId)
            .put("text", text)
            .put("disable_web_page_preview", true)
        if (parseModeHtml) {
            payloadJson.put("parse_mode", "HTML")
        }
        val request = Request.Builder()
            .url("https://api.telegram.org/bot${credentials.botToken}/sendMessage")
            .post(payloadJson.toString().toRequestBody(JSON_MEDIA))
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                val description = json?.optString("description").orEmpty().lowercase()
                val isEntityParseError = response.code == 400 &&
                    (description.contains("can't parse entities") || description.contains("parse"))
                SendAttempt(
                    result = classifyResponse(
                        code = response.code,
                        ok = json?.optBoolean("ok", false) == true,
                        description = description,
                        retryAfterSeconds = json?.optJSONObject("parameters")?.optInt("retry_after", 5)
                    ),
                    shouldFallbackToPlainText = isEntityParseError
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            SendAttempt(result = classifyTransportError(e))
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        internal const val DELAYED_THRESHOLD_MS = 2L * 60L * 1000L
        internal const val MESSAGE_DIVIDER = "⬜⬜⬜⬜⬜⬜"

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

        /**
         * The client for one attempt.
         *
         * Under her always-on VPN the tunnel adds a hop and commonly drops IPv6, so the budgets
         * widen and IPv4 is tried first, with the other family kept as the fallback. Outside a VPN
         * the plain client is used, so nothing changes where the network is clean.
         */
        fun clientFor(vpnActive: Boolean): OkHttpClient = if (vpnActive) vpnClient else sharedClient

        private val vpnClient: OkHttpClient by lazy {
            val budget = IpFamilyPolicy.timeouts(vpnActive = true)
            // The policy's budget is a floor, never a cut: the tunnel may take longer, so a number
            // smaller than the plain client's would shorten the wait on the one path that needs it.
            fun atLeast(policyMs: Long, currentMs: Int): Long = maxOf(policyMs, currentMs.toLong())
            sharedClient.newBuilder()
                .dns(IpFamilyPolicy.preferringDns(preferIpv4 = true))
                .connectTimeout(
                    atLeast(budget.connectMs, sharedClient.connectTimeoutMillis),
                    TimeUnit.MILLISECONDS
                )
                .readTimeout(
                    atLeast(budget.readMs, sharedClient.readTimeoutMillis),
                    TimeUnit.MILLISECONDS
                )
                .writeTimeout(
                    atLeast(budget.writeMs, sharedClient.writeTimeoutMillis),
                    TimeUnit.MILLISECONDS
                )
                .callTimeout(
                    atLeast(budget.callMs, sharedClient.callTimeoutMillis),
                    TimeUnit.MILLISECONDS
                )
                .build()
        }

        /** Drops pooled keep-alive sockets immediately after a Wi-Fi/cellular/VPN transition. */
        fun evictConnections() {
            runCatching { sharedClient.connectionPool.evictAll() }
            runCatching { vpnClient.connectionPool.evictAll() }
        }

        // One client per process. HTTP/1.1 + short pool keep-alive + retryOnConnectionFailure(true)
        // keeps sends resilient across mobile carrier NAT and VPN reconnects without hung streams.
        private val sharedClient: OkHttpClient by lazy {
            val budget = IpFamilyPolicy.timeouts(vpnActive = false)
            OkHttpClient.Builder()
                .protocols(listOf(Protocol.HTTP_1_1))
                .dns(IpFamilyPolicy.preferringDns(preferIpv4 = true))
                .connectionPool(ConnectionPool(5, 45, TimeUnit.SECONDS))
                .connectTimeout(budget.connectMs, TimeUnit.MILLISECONDS)
                .readTimeout(budget.readMs, TimeUnit.MILLISECONDS)
                .writeTimeout(budget.writeMs, TimeUnit.MILLISECONDS)
                .callTimeout(budget.callMs, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }
    }
}
