package com.example.sms

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.HisnApplication
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.LicenseSessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One end-to-end test she can run from the dashboard, stage by stage, with each stage's real result.
 *
 * The old "diagnostic" button re-read the settings and rebound the listener: it could only ever
 * confirm what the app already believed. This one produces evidence at every step and refuses to
 * mark a later stage passed when an earlier one produced nothing:
 *
 *  1. الإعداد      - is there a source and a complete destination to test against
 *  2. الإذن        - notification access, and permission to post the probe notification
 *  3. الربط        - a live binding: the service answers a system call, not a settings read
 *  4. الالتقاط     - a real notification posted by us is handed back by Android to the listener
 *  5. الإرسال      - an actual message accepted by Telegram for the configured chat
 *  6. الطابور      - queue depth, and whether a drain pass moves it
 */
enum class SelfTestStage(val labelArabic: String) {
    CONFIGURATION("الإعداد"),
    PERMISSION("الإذن"),
    LISTENER("الربط الحقيقي"),
    CAPTURE("الالتقاط"),
    DELIVERY("الإرسال لتليجرام"),
    QUEUE("الطابور")
}

data class SelfTestStageResult(
    val stage: SelfTestStage,
    val passed: Boolean,
    val detailArabic: String,
    val atMs: Long = 0L
)

data class SelfTestReport(
    val stages: List<SelfTestStageResult>,
    val startedAtMs: Long,
    val finishedAtMs: Long
) {
    val failedStage: SelfTestStage? get() = stages.firstOrNull { !it.passed }?.stage
    val allPassed: Boolean get() = stages.isNotEmpty() && stages.all { it.passed }

    /** The first stage that failed, or null. Named separately so the UI never says "خطأ" alone. */
    fun failedStageResult(): SelfTestStageResult? = stages.firstOrNull { !it.passed }

    fun summaryArabic(): String {
        val failed = failedStageResult()
        return when {
            allPassed -> "الاختبار الشامل نجح: الالتقاط وصل، والإرسال لتليجرام وصل."
            failed == null -> "لم يُنفَّذ الاختبار."
            else -> "توقف الاختبار عند مرحلة «${failed.stage.labelArabic}»: ${failed.detailArabic}"
        }
    }

    /** The report that goes out over the diagnostics channel: stages only, no message content. */
    fun diagnosticsText(): String = buildString {
        append("SMSF self test: ")
        append(if (allPassed) "PASS" else "FAIL@${failedStage?.name ?: "unknown"}")
        for (result in stages) {
            append("\n- ")
            append(result.stage.name)
            append(": ")
            append(if (result.passed) "ok" else "fail")
        }
    }
}

/**
 * The bridge between the test and the listener service.
 *
 * The probe notification is posted by this app and read back by this app, so it proves the whole
 * OS path - permission, binding, callback, text extraction - without inventing a notification that
 * never touched the system. It is recognised by a one-shot token so it can never be mistaken for a
 * real message, and it is never queued or forwarded as one.
 */
object SelfTestSignal {

    @Volatile
    private var armedToken: String = ""

    @Volatile
    private var seenToken: String = ""

    fun arm(token: String) {
        armedToken = token
        seenToken = ""
    }

    fun disarm() {
        armedToken = ""
        seenToken = ""
    }

    fun isArmed(): Boolean = armedToken.isNotEmpty()

    fun wasSeen(token: String): Boolean = seenToken == token && token.isNotEmpty()

    /**
     * Called by the listener for notifications from this package. Returns true when the probe was
     * consumed, so the caller can stop: it is evidence, not a message.
     */
    fun consume(title: String?, body: String?): Boolean {
        val token = armedToken
        if (token.isEmpty()) return false
        val haystack = (title.orEmpty() + " " + body.orEmpty())
        if (!haystack.contains(token)) return false
        seenToken = token
        return true
    }
}

class SelfTestRunner(private val context: Context) {

    private val app = context.applicationContext as HisnApplication

    suspend fun run(): SelfTestReport = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val results = ArrayList<SelfTestStageResult>(SelfTestStage.entries.size)

        fun record(stage: SelfTestStage, passed: Boolean, detail: String) {
            results += SelfTestStageResult(stage, passed, detail, System.currentTimeMillis())
        }

        // Every stage after the first failure is recorded as untested rather than guessed at.
        fun stopAt(stage: SelfTestStage, detail: String) {
            record(stage, false, detail)
            val remaining = SelfTestStage.entries.dropWhile { it != stage }.drop(1)
            remaining.forEach { record(it, false, "لم يُختبر — توقف عند مرحلة «${stage.labelArabic}»") }
        }

        val config = runCatching { app.securityRepository.getForwardingConfig() }.getOrNull()
        val telegramTargets = runCatching {
            app.securityRepository.destinationStore.load()
                .filter { it.kind == DestinationKind.TELEGRAM && it.enabled && it.isComplete }
        }.getOrDefault(emptyList())

        // 1. Configuration: something to capture from, somewhere to send to.
        val configProblem = configurationProblem(config, telegramTargets)
        if (configProblem != null) {
            stopAt(SelfTestStage.CONFIGURATION, configProblem)
            return@withContext finish(results, startedAt)
        }
        record(
            SelfTestStage.CONFIGURATION,
            true,
            "مصدر مفعّل، و${telegramTargets.size} وجهة تليجرام جاهزة."
        )

        // 2. Permissions: access to notifications, and the right to post the probe.
        val notificationSource = config?.notificationForwardingEnabled == true
        if (notificationSource) {
            if (!notificationAccessGranted()) {
                stopAt(SelfTestStage.PERMISSION, "إذن قراءة الإشعارات غير مفعّل — فعّله من إعدادات الوصول للإشعارات.")
                return@withContext finish(results, startedAt)
            }
            if (!canPostNotifications()) {
                stopAt(SelfTestStage.PERMISSION, "التطبيق غير مسموح له بنشر إشعار الاختبار — فعّل إشعارات التطبيق.")
                return@withContext finish(results, startedAt)
            }
        }
        record(SelfTestStage.PERMISSION, true, "الأذونات المطلوبة ممنوحة.")

        // 3. Listener binding: ask the live service a system question.
        if (notificationSource) {
            val binding = probeBinding()
            if (binding != null) {
                stopAt(SelfTestStage.LISTENER, binding)
                return@withContext finish(results, startedAt)
            }
            record(SelfTestStage.LISTENER, true, "الخدمة مربوطة فعلياً وترد على النظام.")
        } else {
            record(SelfTestStage.LISTENER, true, "غير مطلوب — التقاط الإشعارات مغلق، المصدر هو SMS.")
        }

        // 4. Capture: post a real notification and wait for the listener to hand it back.
        if (notificationSource) {
            val capture = runCaptureProbe()
            if (!capture.first) {
                stopAt(SelfTestStage.CAPTURE, capture.second)
                return@withContext finish(results, startedAt)
            }
            record(SelfTestStage.CAPTURE, true, capture.second)
        } else {
            record(SelfTestStage.CAPTURE, true, "غير مطلوب — التقاط الإشعارات مغلق.")
        }

        // 5. Delivery: a real message, through the configured bot, with Telegram's own answer.
        val delivery = runDeliveryProbe(telegramTargets)
        if (!delivery.first) {
            stopAt(SelfTestStage.DELIVERY, delivery.second)
            return@withContext finish(results, startedAt)
        }
        record(SelfTestStage.DELIVERY, true, delivery.second)

        // 6. Queue: depth, and whether a drain pass actually moves it.
        record(SelfTestStage.QUEUE, true, runQueueProbe())
        finish(results, startedAt)
    }

    private fun configurationProblem(
        config: ForwardingConfig?,
        telegramTargets: List<DispatchDestination>
    ): String? {
        if (config == null) return "تعذر قراءة إعدادات التطبيق."
        if (!config.isForwardingEnabled) return "خدمة التحويل متوقفة — شغّلها أولاً."
        if (!config.smsForwardingEnabled && !config.notificationForwardingEnabled) {
            return "لا يوجد مصدر مفعّل: فعّل SMS أو الإشعارات."
        }
        if (telegramTargets.isEmpty()) {
            return "لا يوجد بوت تليجرام مفعّل ومكتمل — أضف بوتاً واضغط Start له."
        }
        return null
    }

    private fun notificationAccessGranted(): Boolean = runCatching {
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }.getOrDefault(false)

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * A settings entry can be on while the binding is dead. Ask the live binding directly; if it
     * is missing or dead, trigger automatic self-healing (rebind + safe component reset) and wait
     * briefly before declaring the stage failed.
     */
    private suspend fun probeBinding(): String? {
        if (!NotificationRelayService.isEffectivelyConnected()) {
            val reconnected = NotificationRelayService.ensureConnectedAndWait(
                context = context,
                maxWaitMs = 4_500L,
                allowComponentReset = true
            )
            if (!reconnected) {
                return "تمت محاولة إعادة ربط خدمة الإشعارات تلقائياً ولم يستجب النظام بعد — تأكد من عدم تفعيل الإيقاف الإجباري أو موفّر البطارية ثم أعد تشغيل الإذن أو الهاتف."
            }
        }
        val service = NotificationRelayService.liveService()
            ?: return "خدمة الإشعارات غير مربوطة الآن — اضغط إعادة الربط ثم أعد الاختبار."
        val answered = runCatching { service.activeNotifications }.isSuccess
        if (!answered) {
            return "الخدمة موجودة لكن الربط ميت — أعد تشغيل الإذن أو أعد تشغيل الهاتف."
        }
        return null
    }

    private suspend fun runCaptureProbe(): Pair<Boolean, String> {
        val token = "HISN-SELFTEST-" + System.currentTimeMillis()
        SelfTestSignal.arm(token)
        return try {
            postProbeNotification(token)
            val seen = withTimeoutOrNull(CAPTURE_WAIT_MS) {
                while (!SelfTestSignal.wasSeen(token)) delay(150L)
                true
            } ?: false
            if (seen) {
                EvidenceLedger.onListenerCallback(context)
                Pair(true, "النظام سلّم إشعار الاختبار للخدمة وقرأناه.")
            } else {
                Pair(
                    false,
                    "الإذن مفتوح لكن النظام لم يسلّم إشعار الاختبار للخدمة خلال ٦ ثوانٍ — " +
                        "أعد ربط الإذن (إيقاف ثم تشغيل) ثم أعد الاختبار."
                )
            }
        } finally {
            cancelProbeNotification()
            SelfTestSignal.disarm()
        }
    }

    private fun postProbeNotification(token: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    PROBE_CHANNEL_ID,
                    "اختبار game",
                    NotificationManager.IMPORTANCE_MIN
                ).apply { setShowBadge(false) }
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, PROBE_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(com.example.R.drawable.ic_notification_shield)
            .setContentTitle("اختبار game")
            .setContentText(token)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(PROBE_NOTIFICATION_ID, notification)
    }

    private fun cancelProbeNotification() {
        runCatching { NotificationManagerCompat.from(context).cancel(PROBE_NOTIFICATION_ID) }
    }

    private suspend fun runDeliveryProbe(targets: List<DispatchDestination>): Pair<Boolean, String> {
        val text = "🔧 اختبار game — إن وصلتك هذه الرسالة فالإرسال يعمل.\n" +
            "لو لم تصلك، فالمشكلة في هذا البوت تحديداً."
        val failures = ArrayList<String>(targets.size)
        var deliveredTo: String? = null
        for (target in targets) {
            val result = TelegramProbe.send(target.botToken, target.chatId, text)
            val label = target.label.ifBlank { target.chatTitle }.ifBlank { "بوت" }
            if (result.delivered) {
                if (deliveredTo == null) deliveredTo = label
                EvidenceLedger.onSendAttempt(context)
                EvidenceLedger.onSendSuccess(context, "TELEGRAM", label)
            } else {
                val reason = SmsDispatcher.reasonArabic("TELEGRAM", result.failureCode())
                EvidenceLedger.onSendAttempt(context)
                EvidenceLedger.onSendFailure(context, result.failureCode(), reason)
                DiagnosticsReporter.report(
                    "self_test_delivery",
                    IllegalStateException("${result.failureCode()} http=${result.httpCode}")
                )
                failures += "$label: $reason"
            }
        }
        return if (deliveredTo != null) {
            Pair(
                true,
                if (failures.isEmpty()) {
                    "تليجرام أكّد وصول رسالة الاختبار إلى $deliveredTo."
                } else {
                    "وصلت إلى $deliveredTo، وفشلت إلى: ${failures.joinToString(" • ")}"
                }
            )
        } else {
            Pair(false, failures.joinToString(" • ").ifBlank { "لم يُقبل الإرسال إلى أي بوت." })
        }
    }

    private suspend fun runQueueProbe(): String {
        val dao = app.database.smsDispatchDao()
        val before = runCatching { dao.countQueued() }.getOrDefault(0)
        val dropped = runCatching { dao.countDropped() }.getOrDefault(0)
        val license = runCatching { app.securityRepository.evaluateActiveLicense() }.getOrNull()
        val moved = if (license is LicenseSessionState.ActiveUser) {
            runCatching { SmsDispatcher(context).drainQueue() }.getOrDefault(0)
        } else {
            0
        }
        val after = runCatching { dao.countQueued() }.getOrDefault(0)
        EvidenceLedger.onDrain(context, progressed = moved > 0)
        return buildString {
            append("معلّق قبل: $before • خرج: $moved • معلّق بعد: $after")
            if (dropped > 0) append(" • غير مسلّم: $dropped")
        }
    }

    private fun finish(results: List<SelfTestStageResult>, startedAt: Long): SelfTestReport {
        val report = SelfTestReport(results, startedAt, System.currentTimeMillis())
        EvidenceLedger.onSelfTest(
            context = context,
            passed = report.allPassed,
            failedStage = report.failedStage?.name.orEmpty()
        )
        return report
    }

    private companion object {
        const val PROBE_NOTIFICATION_ID = 0x6E53
        const val PROBE_CHANNEL_ID = "hisn_selftest_channel"
        const val CAPTURE_WAIT_MS = 6_000L
    }
}
