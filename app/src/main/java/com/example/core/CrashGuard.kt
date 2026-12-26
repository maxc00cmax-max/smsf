package com.example.core

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.sms.SmsForwardService

/**
 * A crash is recorded, announced, and followed by an attempt to bring the service back.
 *
 * Without this the app dies silently: the phone keeps receiving SMS and nothing forwards them, and
 * nothing on screen says why. The handler writes the fault down, posts one alert naming it, schedules
 * the forward service to start again a few seconds later, and then lets the system finish the crash
 * the way it normally would - the process is going to end either way, so the recovery has to be
 * something that survives it.
 */
object CrashGuard {

    private const val PREFS = "hisn_crash_guard"
    private const val KEY_LAST_MS = "last_crash_ms"
    private const val KEY_LAST_TEXT = "last_crash_text"
    private const val KEY_LAST_THREAD = "last_crash_thread"
    private const val KEY_LAST_DETAIL = "last_crash_detail"
    private const val KEY_PENDING_RECOVERY = "pending_recovery"
    private const val KEY_COUNT = "crash_count"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Plain Arabic sentence: no stack trace, no class dump, nothing she cannot act on. */
    fun describe(threadName: String, throwable: Throwable): String {
        val kind = throwable.javaClass.simpleName.ifBlank { "خطأ" }
        // Only the first line: a stack trace in a notification is noise she cannot use.
        val raw = throwable.message.orEmpty().lineSequence().firstOrNull().orEmpty().trim()
        val detail = TextCut.at(raw, 160)
        val where = threadName.ifBlank { "الخلفية" }
        return if (detail.isBlank()) {
            "التطبيق وقف بسبب خطأ داخلي ($kind) في $where."
        } else {
            "التطبيق وقف بسبب خطأ داخلي ($kind) في $where: $detail"
        }
    }

    /**
     * What the fault said, two lines of it.
     *
     * One line was not enough: a regex fault puts the pattern on the second line and a file fault
     * puts the path there, so a crash notice with only the first line leaves nothing to fix. The
     * notification stays one sentence; this is what the log keeps and the screen shows.
     */
    fun detail(throwable: Throwable): String = TextCut.at(
        throwable.message.orEmpty().lineSequence().take(2).joinToString("\n").trim(),
        400
    )

    @Volatile private var installed = false

    fun install(app: Application) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { record(app, thread.name, error) }
            runCatching { announce(app, thread.name, error) }
            runCatching { scheduleRestart(app) }
            if (previous != null) previous.uncaughtException(thread, error)
            else android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    fun record(context: Context, threadName: String, throwable: Throwable) {
        val store = prefs(context)
        store.edit()
            .putLong(KEY_LAST_MS, System.currentTimeMillis())
            .putString(KEY_LAST_TEXT, describe(threadName, throwable))
            .putString(KEY_LAST_THREAD, threadName)
            .putString(KEY_LAST_DETAIL, detail(throwable))
            .putInt(KEY_COUNT, store.getInt(KEY_COUNT, 0) + 1)
            .putBoolean(KEY_PENDING_RECOVERY, true)
            .apply()
    }

    private fun announce(context: Context, threadName: String, throwable: Throwable) {
        com.example.sms.FailureAlertNotifier.postMessage(
            context,
            "التطبيق وقف — بنحاول نرجّعه",
            describe(threadName, throwable) + " الخدمة هتحاول ترجع تلقائياً، ومفيش رسالة بتضيع.",
            System.currentTimeMillis()
        )
    }

    private fun scheduleRestart(context: Context) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, SmsForwardService::class.java)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val pending = PendingIntent.getForegroundService(context, RESTART_REQUEST, intent, flags)
        val at = System.currentTimeMillis() + 5_000L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        } else {
            manager.setExact(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    private const val RESTART_REQUEST = 5512

    data class LastCrash(
        val atMs: Long,
        val text: String,
        val count: Int,
        val detail: String = ""
    )

    fun lastCrash(context: Context): LastCrash? {
        val store = prefs(context)
        val at = store.getLong(KEY_LAST_MS, 0L)
        if (at <= 0L) return null
        return LastCrash(
            at,
            store.getString(KEY_LAST_TEXT, "").orEmpty(),
            store.getInt(KEY_COUNT, 0),
            store.getString(KEY_LAST_DETAIL, "").orEmpty()
        )
    }

    /** Called when the service is back up: clears the flag and, once, tells her we recovered. */
    fun consumeRecovery(context: Context): Boolean {
        val store = prefs(context)
        if (!store.getBoolean(KEY_PENDING_RECOVERY, false)) return false
        store.edit().putBoolean(KEY_PENDING_RECOVERY, false).apply()
        runCatching {
            com.example.sms.FailureAlertNotifier.postMessage(
                context,
                "رجعنا شغالين",
                "التطبيق رجع بعد التوقف، والطابور اتحفظ زي ما هو.",
                System.currentTimeMillis()
            )
        }
        return true
    }
}
