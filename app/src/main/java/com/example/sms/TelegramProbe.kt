package com.example.sms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * One real send to one bot, keeping the answer Telegram gave.
 *
 * The forwarding channel maps a failure onto a retry state and moves on, which is right for the
 * queue and useless for a test: the shop needs the status code and Telegram's own words. This probe
 * does exactly one sendMessage and reports what came back, including the case that used to hide -
 * HTTP 200 with `ok:false`, which is a rejection wearing a success code.
 */
data class TelegramProbeResult(
    val httpCode: Int,
    val ok: Boolean,
    val description: String,
    val transportError: String = ""
) {
    val delivered: Boolean get() = ok && httpCode in 200..299

    /** The same vocabulary the queue uses, so the reason reads the same in both places. */
    fun failureCode(): String = when {
        transportError.isNotBlank() -> transportError
        delivered -> "delivered"
        httpCode == 401 -> "token_rejected"
        httpCode == 403 -> if (description.contains("blocked")) "bot_blocked" else "bot_not_in_chat"
        httpCode == 400 -> when {
            description.contains("upgraded to a supergroup") -> "chat_migrated"
            description.contains("chat not found") -> "chat_not_found"
            else -> "bad_request"
        }
        httpCode == 429 -> "rate_limited"
        // A 200 with ok:false still carries Telegram's reason, so name the reason rather than the
        // status: "chat not found" is what she can act on, "api_ok_false" is not.
        httpCode in 200..299 -> when {
            description.contains("chat not found") -> "chat_not_found"
            description.contains("upgraded to a supergroup") -> "chat_migrated"
            description.contains("blocked") -> "bot_blocked"
            else -> "api_ok_false"
        }
        httpCode >= 500 -> "telegram_unavailable"
        else -> "unexpected_status_$httpCode"
    }
}

object TelegramProbe {

    internal val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            // No call may outlive this, whatever the socket does.
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /** Parses one API answer. Pure, so the 200-with-ok:false case is covered by a unit test. */
    fun parse(httpCode: Int, rawBody: String): TelegramProbeResult {
        val json = runCatching { JSONObject(rawBody) }.getOrNull()
            ?: return TelegramProbeResult(httpCode, false, "")
        return TelegramProbeResult(
            httpCode = httpCode,
            ok = json.optBoolean("ok", false),
            description = json.optString("description").orEmpty()
        )
    }

    suspend fun send(
        botToken: String,
        chatId: String,
        text: String,
        httpClient: OkHttpClient = client
    ): TelegramProbeResult = withContext(Dispatchers.IO) {
        if (botToken.isBlank() || chatId.isBlank()) {
            return@withContext TelegramProbeResult(0, false, "", "not_connected")
        }
        val body = FormBody.Builder()
            .add("chat_id", chatId)
            .add("text", text)
            .add("disable_web_page_preview", "true")
            .build()
        val request = Request.Builder()
            .url("https://api.telegram.org/bot$botToken/sendMessage")
            .post(body)
            .build()
        try {
            httpClient.newCall(request).execute().use { response ->
                parse(response.code, response.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            TelegramProbeResult(0, false, "", transportCode(e))
        }
    }

    /** A network failure is named, never reported as a rejection: the difference matters to her. */
    internal fun transportCode(error: IOException): String = when (error) {
        is UnknownHostException, is NoRouteToHostException -> "no_network"
        is ConnectException -> "no_network"
        is SocketTimeoutException -> "network_timeout"
        is SSLException -> "network_tls"
        else -> "network_error"
    }
}
