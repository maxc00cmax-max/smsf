package com.example.core

import android.content.Context

/**
 * If one feature keeps throwing, that feature stops instead of the app.
 *
 * The rule: the same feature failing [THRESHOLD] times inside [WINDOW_MS] disables that feature,
 * tells her which one stopped and why, and leaves everything else running. The disable is temporary -
 * after [AUTO_RECOVER_MS] the feature is tried again and, if it works, a recovery line is posted - so
 * a bug can never leave a switch permanently dead with no way back.
 */
object FaultGuard {

    const val WINDOW_MS = 10 * 60_000L
    const val THRESHOLD = 3
    const val AUTO_RECOVER_MS = 30 * 60_000L

    object Feature {
        const val TELEGRAM_SEND = "telegram_send"
        const val FORWARD_LOOP = "forward_loop"
        const val NOTIFICATION_CAPTURE = "notification_capture"
        const val HEALTH_WATCH = "health_watch"
        const val SELF_TEST = "self_test"
        const val MONEY_POLLER = "money_poller"
        const val DIAGNOSTICS = "diagnostics"

        val ALL = listOf(
            TELEGRAM_SEND, FORWARD_LOOP, NOTIFICATION_CAPTURE,
            HEALTH_WATCH, SELF_TEST, MONEY_POLLER, DIAGNOSTICS
        )

        fun arabic(feature: String): String = when (feature) {
            TELEGRAM_SEND -> "إرسال تليجرام"
            FORWARD_LOOP -> "حلقة التحويل"
            NOTIFICATION_CAPTURE -> "التقاط الإشعارات"
            HEALTH_WATCH -> "مراقبة الحالة"
            SELF_TEST -> "الفحص الذاتي"
            MONEY_POLLER -> "متابعة رسائل الموبايل"
            DIAGNOSTICS -> "قناة التشخيص"
            else -> "خاصية غير معروفة"
        }
    }

    /** The pure part: what should happen to a feature that just failed at [nowMs]. */
    data class Verdict(val recentFaults: List<Long>, val disableNow: Boolean)

    fun decide(previousFaults: List<Long>, nowMs: Long): Verdict {
        val recent = previousFaults.filter { nowMs - it <= WINDOW_MS && it <= nowMs } + nowMs
        return Verdict(recent, recent.size >= THRESHOLD)
    }

    data class Disabled(val feature: String, val reason: String, val sinceMs: Long)

    private const val PREFS = "hisn_fault_guard"
    private val stateLock = Any()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun timesKey(feature: String) = "faults_$feature"
    private fun sinceKey(feature: String) = "disabled_since_$feature"
    private fun reasonKey(feature: String) = "disabled_reason_$feature"

    fun isEnabled(context: Context, feature: String): Boolean {
        val shouldRecover = synchronized(stateLock) {
            val since = prefs(context).getLong(sinceKey(feature), 0L)
            if (since <= 0L) return true
            System.currentTimeMillis() - since >= AUTO_RECOVER_MS
        }
        if (shouldRecover) {
            reEnable(context, feature, notify = true)
            return true
        }
        return false
    }

    fun disabled(context: Context): List<Disabled> = synchronized(stateLock) {
        val store = prefs(context)
        Feature.ALL.mapNotNull { feature ->
            val since = store.getLong(sinceKey(feature), 0L)
            if (since <= 0L) null
            else Disabled(feature, store.getString(reasonKey(feature), "").orEmpty(), since)
        }
    }

    /**
     * Records one fault. Returns the feature's new state so the caller knows whether to carry on.
     * Disabling is written once; a second fault on an already disabled feature changes nothing.
     */
    fun recordFault(context: Context, feature: String, reason: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        return synchronized(stateLock) {
            val store = prefs(context)
            val previous = store.getString(timesKey(feature), "").orEmpty()
                .split(',').mapNotNull { it.trim().toLongOrNull() }
            val verdict = decide(previous, nowMs)
            val editor = store.edit().putString(timesKey(feature), verdict.recentFaults.joinToString(","))
            val alreadyDisabled = store.getLong(sinceKey(feature), 0L) > 0L
            if (verdict.disableNow && !alreadyDisabled) {
                editor
                    .putLong(sinceKey(feature), nowMs)
                    .putString(reasonKey(feature), TextCut.at(reason.trim(), 160))
                    .apply()
                false
            } else {
                editor.apply()
                !alreadyDisabled
            }
        }
    }

    fun reEnable(context: Context, feature: String, notify: Boolean = false) {
        val shouldNotify = synchronized(stateLock) {
            val store = prefs(context)
            val wasDisabled = store.getLong(sinceKey(feature), 0L) > 0L
            store.edit()
                .remove(sinceKey(feature))
                .remove(reasonKey(feature))
                .putString(timesKey(feature), "")
                .apply()
            notify && wasDisabled
        }
        if (shouldNotify) {
            runCatching {
                com.example.sms.FailureAlertNotifier.postMessage(
                    context,
                    "رجعنا شغّلنا ${Feature.arabic(feature)}",
                    "الخاصية اشتغلت تاني بعد ما كانت متوقفة مؤقتاً.",
                    System.currentTimeMillis()
                )
            }
        }
    }

    /**
     * Runs one feature's work. A throw is recorded instead of escaping: three in ten minutes and the
     * feature stops, with one alert naming it. Cancellation still passes through - that is the
     * runtime asking the work to stop, not a fault.
     */
    inline fun guarded(context: Context, feature: String, block: () -> Unit) {
        if (!isEnabled(context, feature)) return
        try {
            block()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val stillEnabled = recordFault(context, feature, t.javaClass.simpleName + ": " + t.message.orEmpty())
            if (!stillEnabled) notifyDisabled(context, feature, t.javaClass.simpleName + ": " + t.message.orEmpty())
        }
    }

    fun notifyDisabled(context: Context, feature: String, reason: String) {
        runCatching {
            com.example.sms.FailureAlertNotifier.postMessage(
                context,
                "وقفت خاصية: " + Feature.arabic(feature),
                disableMessage(feature, reason),
                System.currentTimeMillis()
            )
        }
    }

    /** Arabic sentence for the phone alert: what stopped, why, and that the rest still runs. */
    fun disableMessage(feature: String, reason: String): String {
        val why = reason.trim().ifBlank { "خطأ متكرر بدون تفصيل" }
        return "${Feature.arabic(feature)} وقفت مؤقتاً بعد $THRESHOLD أخطاء متتالية: $why. " +
            "باقي التطبيق شغال، وهترجع لوحدها بعد ${AUTO_RECOVER_MS / 60_000} دقيقة."
    }
}
