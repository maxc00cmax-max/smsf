package com.example.data.channel

import com.example.data.cloud.TelegramChatCandidate
import kotlinx.coroutines.CancellationException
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
 * Connects a Telegram bot without any backend.
 *
 * The gated build gets its bot token and chat id from the licence server, which is the right
 * shape when there is a server: the server is the store of record and an admin attaches the bot.
 * The ungated build has no licence and no server, so this class does the same job directly
 * against api.telegram.org: prove the token with getMe, find the chat the shop has already
 * started with getUpdates, and prove the whole path with a real message. Nothing is saved
 * anywhere until the test message actually arrives.
 *
 * The parsing is separated from the network calls on purpose: the parsers are pure functions with
 * tests, so the shapes Telegram returns are pinned without a network in the test suite.
 */
class TelegramDirectConnector(
    private val httpClient: OkHttpClient = defaultClient()
) {

    sealed interface Outcome {
        data class Connected(val credentials: TelegramCredentials) : Outcome
        data class NeedsSelection(val candidates: List<TelegramChatCandidate>) : Outcome
        data class Failed(val message: String) : Outcome
    }

    suspend fun connect(botToken: String, chatId: String = ""): Outcome = withContext(Dispatchers.IO) {
        val token = com.example.data.DispatchDestination.cleanTelegramInput(botToken)
        if (!BOT_TOKEN_PATTERN.matches(token)) {
            return@withContext Outcome.Failed("صيغة توكن البوت غير صحيحة — انسخه كاملاً من BotFather")
        }
        try {
            val me = call("https://api.telegram.org/bot$token/getMe", null)
            if (!me.ok) {
                return@withContext Outcome.Failed(
                    if (me.unauthorized) "التوكن غير صالح أو تم إلغاؤه من BotFather"
                    else "تعذر التحقق من التوكن: ${me.description.ifBlank { "لا يوجد اتصال" }}"
                )
            }
            val botUsername = parseBotUsername(me.body) ?: ""

            var target = com.example.data.DispatchDestination.cleanTelegramInput(chatId)
            var chosen: TelegramChatCandidate? = null
            if (target.isEmpty()) {
                val updates = call("https://api.telegram.org/bot$token/getUpdates?limit=100", null)
                if (!updates.ok) {
                    return@withContext Outcome.Failed(
                        when {
                            updates.unauthorized -> "التوكن غير صالح أو تم إلغاؤه من BotFather"
                            updates.statusCode == 409 || updates.description.contains("webhook", ignoreCase = true) ->
                                "البوت مرتبط بـ Webhook نشط — احذفه أو أدخل Chat ID يدوياً أو أنشئ بوتاً جديداً"
                            else -> "تعذر قراءة محادثات البوت: ${updates.description.ifBlank { "لا يوجد اتصال" }}"
                        }
                    )
                }
                val chats = parseChats(updates.body)
                if (chats.isEmpty()) {
                    return@withContext Outcome.Failed(
                        "لم نجد أي محادثة مع البوت. افتح البوت في تليجرام واضغط Start ثم أعد المحاولة"
                    )
                }
                if (chats.size > 1) {
                    return@withContext Outcome.NeedsSelection(chats)
                }
                chosen = chats.first()
                target = chosen.chatId
            }

            val sent = call(
                "https://api.telegram.org/bot$token/sendMessage",
                JSONObject()
                    .put("chat_id", target)
                    .put("text", TEST_MESSAGE)
                    .toString()
            )
            if (!sent.ok) {
                return@withContext Outcome.Failed(describeSendFailure(sent))
            }

            Outcome.Connected(
                TelegramCredentials(
                    botToken = token,
                    chatId = target,
                    chatType = chosen?.type.orEmpty(),
                    chatTitle = chosen?.title.orEmpty(),
                    botUsername = botUsername,
                    fetchedAtMs = System.currentTimeMillis()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            Outcome.Failed("تعذر الاتصال بتليجرام — تحقق من الإنترنت وحاول مرة أخرى (${e.message ?: "شبكة"})")
        } catch (e: org.json.JSONException) {
            Outcome.Failed("رد غير مفهوم من تليجرام — أعد المحاولة (${e.message ?: "صيغة"})")
        }
    }

    private class Reply(
        val ok: Boolean,
        val statusCode: Int,
        val unauthorized: Boolean,
        val description: String,
        val body: JSONObject
    )

    private fun call(url: String, jsonBody: String?): Reply {
        val builder = Request.Builder().url(url)
        if (jsonBody == null) {
            builder.get()
        } else {
            builder.post(jsonBody.toRequestBody(JSON_MEDIA))
        }
        httpClient.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
            return Reply(
                ok = response.isSuccessful && json.optBoolean("ok", false),
                statusCode = response.code,
                unauthorized = response.code == 401,
                description = json.optString("description"),
                body = json
            )
        }
    }

    private fun describeSendFailure(reply: Reply): String = when {
        reply.unauthorized -> "التوكن غير صالح أو تم إلغاؤه من BotFather"
        reply.description.contains("blocked", ignoreCase = true) -> "البوت محظور. افتح البوت في تليجرام واضغط Start"
        reply.description.contains("upgraded to a supergroup", ignoreCase = true) ->
            "تم ترقية المجموعة إلى Supergroup — أعد ربط البوت بالمعرّف الجديد"
        reply.description.contains("chat not found", ignoreCase = true) ->
            "لم نجد المحادثة. افتح البوت واضغط Start ثم أعد المحاولة"
        reply.description.contains("deactivated", ignoreCase = true) ->
            "حساب تليجرام هذا غير مفعّل"
        reply.description.isNotBlank() -> "تعذر إرسال رسالة الاختبار: ${reply.description}"
        else -> "تعذر إرسال رسالة الاختبار"
    }

    companion object {
        const val TEST_MESSAGE = "رسالة تجريبية من game. إن وصلتك هذه الرسالة فقناة تليجرام تعمل."

        // BotFather tokens look like 123456789:AA... with a numeric bot id and URL-safe payload.
        private val BOT_TOKEN_PATTERN = Regex("^[0-9]{5,16}:[A-Za-z0-9_-]{25,100}$")
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        internal fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .build()

        /** The bot's @username, from a getMe reply. */
        fun parseBotUsername(body: JSONObject): String? {
            val username = body.optJSONObject("result")?.optString("username").orEmpty()
            return username.ifBlank { null }
        }

        /**
         * Every distinct chat that has written to the bot, posted in a channel it belongs to, or
         * added it as a member/admin, newest text kept.
         *
         * Telegram returns updates oldest first and keeps them for 24 hours, so the last message
         * for a chat is the most useful line to show when asking which chat to use.
         */
        fun parseChats(body: JSONObject): List<TelegramChatCandidate> {
            val updates = body.optJSONArray("result") ?: JSONArray()
            val byChat = LinkedHashMap<String, TelegramChatCandidate>()
            for (i in 0 until updates.length()) {
                val update = updates.optJSONObject(i) ?: continue
                val message = update.optJSONObject("message")
                    ?: update.optJSONObject("channel_post")
                val myChatMember = if (message == null) update.optJSONObject("my_chat_member") else null
                val memberStatus = myChatMember?.optJSONObject("new_chat_member")?.optString("status").orEmpty()
                if (myChatMember != null && (memberStatus == "left" || memberStatus == "kicked")) continue
                val chat = (message ?: myChatMember)?.optJSONObject("chat") ?: continue
                val id = chat.optLong("id", 0L)
                if (id == 0L) continue
                val key = id.toString()
                val title = chat.optString("title").ifBlank {
                    listOf(chat.optString("first_name"), chat.optString("last_name"))
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                        .ifBlank { chat.optString("username") }
                }
                val lastText = message?.optString("text").orEmpty().ifBlank {
                    if (myChatMember != null) "تمت إضافة البوت" else byChat[key]?.lastText.orEmpty()
                }
                byChat[key] = TelegramChatCandidate(
                    chatId = key,
                    type = chat.optString("type"),
                    title = title,
                    lastText = lastText
                )
            }
            return byChat.values.toList()
        }
    }
}
