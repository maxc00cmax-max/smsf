package com.example.core

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Whether the bot is answering, in one line she can read.
 *
 * The bot went silent while every press showed as delivered, and nothing on screen said so. This
 * records the last successful poll and the last refusal, so the state is visible and the cause is
 * named: a second poller (409), a dead token, or the network.
 */
object BotHealth {

    private const val PREFS = "hisn_bot_health"
    private const val KEY_OK_MS = "last_poll_ok_ms"
    private const val KEY_FAIL_MS = "last_fail_ms"
    private const val KEY_FAIL = "last_fail_reason"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun recordOk(context: Context, nowMs: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_OK_MS, nowMs).apply()
    }

    fun recordFailure(context: Context, reason: String, nowMs: Long = System.currentTimeMillis()) {
        prefs(context).edit()
            .putLong(KEY_FAIL_MS, nowMs)
            .putString(KEY_FAIL, reason)
            .apply()
    }

    /** A poll that keeps failing after a good one is a bot that stopped answering. */
    fun arabic(context: Context): String {
        val store = prefs(context)
        val ok = store.getLong(KEY_OK_MS, 0L)
        val fail = store.getLong(KEY_FAIL_MS, 0L)
        val reason = store.getString(KEY_FAIL, "").orEmpty()
        val format = SimpleDateFormat("HH:mm", Locale.US)
        return when {
            ok == 0L && fail == 0L -> "بوت تليجرام: لسه ما اتناداتش."
            fail > ok -> "بوت تليجرام: مش بيرد — " + reasonArabic(reason) +
                " (آخر محاولة " + format.format(Date(fail)) + ")"
            else -> "بوت تليجرام: شغال — آخر رد " + format.format(Date(ok))
        }
    }

    fun reasonArabic(reason: String): String = when (reason) {
        "conflict_409" -> "فيه اتصال تاني بنفس البوت (409). التطبيق بيوقف المكرر ويرجع لوحده."
        "unauthorized" -> "توكن البوت مرفوض. محتاج ربط جديد."
        "network" -> "مفيش وصول لتيليجرام من الشبكة."
        "" -> "سبب غير مسجل"
        else -> "خطأ: " + reason
    }
}
