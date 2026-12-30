package com.example.sms

import com.example.core.TextCut
import android.util.Log
import com.example.BuildConfig
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A diagnostics path that nothing the shop can switch off will silence.
 *
 * It is deliberately independent of the forwarding configuration: it reads its own credential
 * (injected at build time, never committed) and it is called from the failure paths before any
 * user setting is consulted, so a crash in the queue, the service or the alarm still reaches
 * Telegram on a phone whose bot is disconnected.
 *
 * What it sends is the stage, the exception class, a trimmed message and the app version. It
 * never sends a message body, a sender, a number or a balance: [buildText] cannot reach them
 * because they are not parameters.
 */
object DiagnosticsReporter {

    private const val TAG = "HisnDiagnostics"
    const val MAX_PER_HOUR = 5
    const val MIN_GAP_MS = 60_000L
    private const val HOUR_MS = 3_600_000L

    internal val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hisn-diagnostics").apply { isDaemon = true }
    }
    private val recent = ArrayDeque<Long>()

    fun isEnabled(token: String, chatId: String): Boolean =
        BuildConfig.DIAGNOSTICS_ENABLED && token.isNotBlank() && chatId.isNotBlank()

    /** The text that goes out: stage, class, trimmed message, version. Nothing else can reach it. */
    fun buildText(
        stage: String,
        error: Throwable?,
        versionCode: Int,
        versionName: String,
        nowMs: Long
    ): String {
        val cls = error?.javaClass?.name ?: "none"
        val detail = TextCut.at(error?.message?.replace('\n', ' ') ?: "", 300)
        return buildString {
            append("SMSF diagnostics\n")
            append("stage: ").append(stage.take(60)).append('\n')
            append("error: ").append(cls).append('\n')
            if (detail.isNotBlank()) append("detail: ").append(detail).append('\n')
            append("version: ").append(versionName).append(" (").append(versionCode).append(")\n")
            append("at: ").append(nowMs)
        }
    }

    /** Rate limit: at most [MAX_PER_HOUR] an hour and at least [MIN_GAP_MS] between two sends. */
    fun shouldSend(nowMs: Long, recentTimes: List<Long>): Boolean {
        val hourAgo = nowMs - HOUR_MS
        if (recentTimes.count { it > hourAgo } >= MAX_PER_HOUR) return false
        val last = recentTimes.maxOrNull() ?: return true
        return nowMs - last >= MIN_GAP_MS
    }

    @Synchronized
    private fun admit(nowMs: Long): Boolean {
        while (recent.isNotEmpty() && nowMs - recent.first() > HOUR_MS) recent.removeFirst()
        if (!shouldSend(nowMs, recent.toList())) return false
        recent.addLast(nowMs)
        return true
    }

    fun report(stage: String, error: Throwable?) {
        val token = BuildConfig.DIAGNOSTICS_BOT_TOKEN
        val chatId = BuildConfig.DIAGNOSTICS_CHAT_ID
        if (!isEnabled(token, chatId)) return
        val now = System.currentTimeMillis()
        if (!admit(now)) return
        val text = buildText(stage, error, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, now)
        executor.execute {
            runCatching {
                val body = FormBody.Builder()
                    .add("chat_id", chatId)
                    .add("text", text)
                    .add("disable_notification", "true")
                    .build()
                val request = Request.Builder()
                    .url("https://api.telegram.org/bot$token/sendMessage")
                    .post(body)
                    .build()
                client.newCall(request).execute().use { response -> response.close() }
            }.onFailure { Log.w(TAG, "diagnostics send failed: ${it.javaClass.simpleName}") }
        }
    }
}
