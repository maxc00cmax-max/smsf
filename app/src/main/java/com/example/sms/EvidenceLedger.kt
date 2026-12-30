package com.example.sms

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Proof that the pipeline actually ran, kept apart from the settings that say it should.
 *
 * The app used to answer "is it working?" from declared state: the switch is on, the permission is
 * granted, the bot is configured. Every one of those can be true on a phone where nothing has ever
 * been captured and nothing has ever reached Telegram, and the screen still said ready. That is a
 * false green, and it is worse than no status at all, because it stops the shop from looking.
 *
 * So every stage of the pipeline now writes a timestamp here when it really happens: the listener
 * bound, a notification arrived and passed the policy, a queue row was written, a send was accepted,
 * a send failed and why. [ProofPolicy] turns those timestamps into a verdict, and a stage with no
 * timestamp is reported as unproven, never as ok.
 */
data class EvidenceSnapshot(
    /** Last time Android bound the listener to this app. */
    val listenerConnectedAtMs: Long = 0L,
    /** Last time Android dropped the binding. Newer than [listenerConnectedAtMs] means it is down. */
    val listenerDisconnectedAtMs: Long = 0L,
    /** Last time any notification was delivered to the listener, selected app or not. */
    val listenerCallbackAtMs: Long = 0L,
    /** Last notification the policy allowed us to read. */
    val captureAllowedAtMs: Long = 0L,
    /** Last notification that produced at least one queue row. This is the capture proof. */
    val captureQueuedAtMs: Long = 0L,
    val capturePackage: String = "",
    val captureLabel: String = "",
    /** Last send attempt of any kind. */
    val sendAttemptAtMs: Long = 0L,
    /** Last send the channel accepted. This is the delivery proof. */
    val sendSuccessAtMs: Long = 0L,
    val sendSuccessChannel: String = "",
    val sendSuccessTarget: String = "",
    /** Last send that failed, with the reason in the words the shop reads. */
    val sendFailureAtMs: Long = 0L,
    val sendFailureCode: String = "",
    val sendFailureArabic: String = "",
    val consecutiveSendFailures: Int = 0,
    /** Last time the drain loop ran, and last time it actually moved a row. */
    val drainAtMs: Long = 0L,
    val drainProgressAtMs: Long = 0L,
    val selfTestAtMs: Long = 0L,
    val selfTestPassed: Boolean = false,
    val selfTestFailedStage: String = ""
) {
    /** True when the newest listener event is a disconnect, or the binding has never happened. */
    fun listenerDown(): Boolean =
        listenerConnectedAtMs == 0L || listenerDisconnectedAtMs > listenerConnectedAtMs
}

/** The four honest answers a pipeline stage can give. */
enum class ProofState {
    /** Nothing has run yet: no evidence either way. Never shown as ok. */
    UNKNOWN,

    /** It ran, and the run is recent enough to mean something now. */
    PROVEN,

    /** It ran once, but not within the freshness window, so it says nothing about now. */
    STALE,

    /** It ran and failed. The reason is carried in the verdict. */
    FAILED
}

data class ProofVerdict(
    val state: ProofState,
    val headlineArabic: String,
    val detailArabic: String,
    val atMs: Long = 0L,
    val ageLabelArabic: String = ""
) {
    val proven: Boolean get() = state == ProofState.PROVEN
}

/**
 * The rules that decide whether a timestamp counts as proof. Pure, so every branch is tested
 * without a device, a network or a clock.
 */
object ProofPolicy {

    /** A pipeline that has not moved in a day is not proof that it works now. */
    const val STALE_AFTER_MS = 24L * 60L * 60L * 1000L

    /** A queue that has not moved for this long is stuck, not busy. */
    const val QUEUE_STUCK_AFTER_MS = 15L * 60L * 1000L

    fun capture(snapshot: EvidenceSnapshot, nowMs: Long): ProofVerdict = when {
        snapshot.captureQueuedAtMs <= 0L && snapshot.captureAllowedAtMs > 0L -> ProofVerdict(
            state = ProofState.UNKNOWN,
            headlineArabic = "الإشعارات تصل لكن لا شيء خرج",
            detailArabic = "قرأنا إشعارات ولم تُوجَّه أي منها — راجع قاعدة الإشعارات والتطبيقات المختارة.",
            atMs = snapshot.captureAllowedAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.captureAllowedAtMs)
        )
        snapshot.captureQueuedAtMs <= 0L && snapshot.listenerCallbackAtMs > 0L -> ProofVerdict(
            state = ProofState.UNKNOWN,
            headlineArabic = "الخدمة تستقبل إشعارات لكن ليس من تطبيق مختار",
            detailArabic = "لم يصل إشعار من أي تطبيق فعّلته — أضف التطبيق الصحيح أو فعّل كل الإشعارات.",
            atMs = snapshot.listenerCallbackAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.listenerCallbackAtMs)
        )
        snapshot.captureQueuedAtMs <= 0L -> ProofVerdict(
            state = ProofState.UNKNOWN,
            headlineArabic = "لم يُلتقط أي إشعار بعد",
            detailArabic = "لا يوجد دليل أن الالتقاط يعمل. شغّل الاختبار الشامل أو انتظر أول إشعار.",
            atMs = 0L
        )
        nowMs - snapshot.captureQueuedAtMs > STALE_AFTER_MS -> ProofVerdict(
            state = ProofState.STALE,
            headlineArabic = "آخر إشعار التُقط قبل أكثر من يوم",
            detailArabic = "التقاط قديم لا يُثبت أنه يعمل الآن. أرسل إشعاراً تجريبياً أو شغّل الاختبار الشامل.",
            atMs = snapshot.captureQueuedAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.captureQueuedAtMs)
        )
        else -> ProofVerdict(
            state = ProofState.PROVEN,
            headlineArabic = "الالتقاط يعمل ومُثبت",
            detailArabic = buildString {
                append("آخر إشعار خرج من التطبيق: ")
                append(snapshot.captureLabel.ifBlank { snapshot.capturePackage })
                append(" • ")
                append(ageArabic(nowMs - snapshot.captureQueuedAtMs))
            },
            atMs = snapshot.captureQueuedAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.captureQueuedAtMs)
        )
    }

    fun delivery(snapshot: EvidenceSnapshot, nowMs: Long): ProofVerdict = when {
        snapshot.sendFailureAtMs > snapshot.sendSuccessAtMs -> ProofVerdict(
            state = ProofState.FAILED,
            headlineArabic = "آخر إرسال فشل",
            detailArabic = snapshot.sendFailureArabic.ifBlank {
                "تعذر الإرسال إلى ${snapshot.sendSuccessTarget.ifBlank { "الوجهة" }}"
            },
            atMs = snapshot.sendFailureAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.sendFailureAtMs)
        )
        snapshot.sendSuccessAtMs <= 0L -> ProofVerdict(
            state = ProofState.UNKNOWN,
            headlineArabic = "لم يصل أي شيء إلى تليجرام بعد",
            detailArabic = "الإعداد سليم لكن لا يوجد إرسال ناجح واحد. شغّل الاختبار الشامل ليتأكد.",
            atMs = 0L
        )
        nowMs - snapshot.sendSuccessAtMs > STALE_AFTER_MS -> ProofVerdict(
            state = ProofState.STALE,
            headlineArabic = "آخر إرسال ناجح قبل أكثر من يوم",
            detailArabic = "لا يوجد دليل حديث أن الإرسال يعمل الآن. شغّل الاختبار الشامل.",
            atMs = snapshot.sendSuccessAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.sendSuccessAtMs)
        )
        else -> ProofVerdict(
            state = ProofState.PROVEN,
            headlineArabic = "الإرسال يعمل ومُثبت",
            detailArabic = "آخر رسالة وصلت ${snapshot.sendSuccessTarget.ifBlank { "الوجهة" }} " +
                ageArabic(nowMs - snapshot.sendSuccessAtMs),
            atMs = snapshot.sendSuccessAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.sendSuccessAtMs)
        )
    }

    fun queue(snapshot: EvidenceSnapshot, queuedCount: Int, nowMs: Long): ProofVerdict = when {
        queuedCount <= 0 -> ProofVerdict(
            state = ProofState.PROVEN,
            headlineArabic = "الطابور فارغ",
            detailArabic = "لا توجد رسائل معلّقة الآن."
        )
        snapshot.drainProgressAtMs <= 0L -> ProofVerdict(
            state = ProofState.FAILED,
            headlineArabic = "الطابور لا يتقدم",
            detailArabic = "يوجد $queuedCount رسالة معلّقة ولم تُسجَّل أي محاولة إرسال ناجحة بعد.",
            atMs = snapshot.drainAtMs
        )
        nowMs - snapshot.drainProgressAtMs > QUEUE_STUCK_AFTER_MS -> ProofVerdict(
            state = ProofState.FAILED,
            headlineArabic = "الطابور متوقف",
            detailArabic = "$queuedCount رسالة معلّقة ولم يخرج شيء " +
                ageArabic(nowMs - snapshot.drainProgressAtMs) + ".",
            atMs = snapshot.drainProgressAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.drainProgressAtMs)
        )
        else -> ProofVerdict(
            state = ProofState.PROVEN,
            headlineArabic = "الطابور يتقدم",
            detailArabic = "$queuedCount رسالة معلّقة، وآخر خروج " +
                ageArabic(nowMs - snapshot.drainProgressAtMs) + ".",
            atMs = snapshot.drainProgressAtMs,
            ageLabelArabic = ageArabic(nowMs - snapshot.drainProgressAtMs)
        )
    }

    /** The pipeline is only proven end to end when both halves have recent evidence. */
    fun endToEnd(capture: ProofVerdict, delivery: ProofVerdict): ProofState = when {
        capture.state == ProofState.FAILED || delivery.state == ProofState.FAILED -> ProofState.FAILED
        capture.proven && delivery.proven -> ProofState.PROVEN
        capture.state == ProofState.STALE || delivery.state == ProofState.STALE -> ProofState.STALE
        else -> ProofState.UNKNOWN
    }

    fun ageArabic(ageMs: Long): String {
        if (ageMs <= 0L) return "الآن"
        val minutes = ageMs / 60_000L
        return when {
            minutes < 1L -> "قبل أقل من دقيقة"
            minutes < 60L -> "قبل $minutes دقيقة"
            minutes < 60L * 24L -> "قبل ${minutes / 60L} ساعة"
            else -> "قبل ${minutes / (60L * 24L)} يوم"
        }
    }
}

/**
 * The store behind [EvidenceSnapshot]. Writes are cheap and in memory first, so a notification
 * arriving on the listener thread never waits on disk.
 */
object EvidenceLedger {

    private const val PREFS_NAME = "hisn_pipeline_evidence"
    private const val KEY_SNAPSHOT = "snapshot"

    /** One marker a minute is plenty to prove the listener is alive. */
    private const val CALLBACK_MARK_GAP_MS = 60_000L

    private val _snapshot = MutableStateFlow(EvidenceSnapshot())
    val snapshotFlow: StateFlow<EvidenceSnapshot> = _snapshot.asStateFlow()

    @Volatile
    private var warmed = false
    private val lock = Any()
    private val writeSeq = AtomicLong(0L)
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hisn-evidence").apply { isDaemon = true }
    }

    fun warm(context: Context) {
        if (warmed) return
        synchronized(lock) {
            if (warmed) return
            val raw = prefs(context).getString(KEY_SNAPSHOT, null).orEmpty()
            _snapshot.value = decode(raw)
            warmed = true
        }
    }

    fun snapshot(context: Context): EvidenceSnapshot {
        warm(context)
        return _snapshot.value
    }

    fun onListenerConnected(context: Context, nowMs: Long = System.currentTimeMillis()) =
        update(context) { it.copy(listenerConnectedAtMs = nowMs) }

    fun onListenerDisconnected(context: Context, nowMs: Long = System.currentTimeMillis()) =
        update(context) { it.copy(listenerDisconnectedAtMs = nowMs) }

    /** Called for every notification the listener is handed, before any policy is consulted. */
    fun onListenerCallback(context: Context, nowMs: Long = System.currentTimeMillis()) =
        update(context) { current ->
            if (nowMs - current.listenerCallbackAtMs < CALLBACK_MARK_GAP_MS) current
            else current.copy(listenerCallbackAtMs = nowMs)
        }

    /** The policy allowed this notification to be read. */
    fun onCaptureAllowed(context: Context, nowMs: Long = System.currentTimeMillis()) =
        update(context) { it.copy(captureAllowedAtMs = nowMs) }

    /** At least one queue row was written for a captured notification: the capture proof. */
    fun onCaptureQueued(
        context: Context,
        packageName: String,
        appLabel: String,
        nowMs: Long = System.currentTimeMillis()
    ) = update(context) {
        it.copy(
            captureQueuedAtMs = nowMs,
            capturePackage = packageName,
            captureLabel = appLabel
        )
    }

    fun onSendAttempt(context: Context, nowMs: Long = System.currentTimeMillis()) =
        update(context) { it.copy(sendAttemptAtMs = nowMs) }

    fun onSendSuccess(
        context: Context,
        channel: String,
        target: String,
        nowMs: Long = System.currentTimeMillis()
    ) = update(context) {
        it.copy(
            sendSuccessAtMs = nowMs,
            sendSuccessChannel = channel,
            sendSuccessTarget = target,
            consecutiveSendFailures = 0
        )
    }

    fun onSendFailure(
        context: Context,
        code: String,
        arabic: String,
        nowMs: Long = System.currentTimeMillis()
    ) = update(context) {
        it.copy(
            sendFailureAtMs = nowMs,
            sendFailureCode = code,
            sendFailureArabic = arabic,
            consecutiveSendFailures = it.consecutiveSendFailures + 1
        )
    }

    /** [progressed] is true only when this pass actually moved a row out of the queue. */
    fun onDrain(context: Context, progressed: Boolean, nowMs: Long = System.currentTimeMillis()) =
        update(context) {
            it.copy(
                drainAtMs = nowMs,
                drainProgressAtMs = if (progressed) nowMs else it.drainProgressAtMs
            )
        }

    fun onSelfTest(
        context: Context,
        passed: Boolean,
        failedStage: String,
        nowMs: Long = System.currentTimeMillis()
    ) = update(context) {
        it.copy(
            selfTestAtMs = nowMs,
            selfTestPassed = passed,
            selfTestFailedStage = failedStage
        )
    }

    fun clear(context: Context) = update(context) { EvidenceSnapshot() }

    private fun update(context: Context, transform: (EvidenceSnapshot) -> EvidenceSnapshot) {
        warm(context)
        val seq = synchronized(lock) {
            _snapshot.value = transform(_snapshot.value)
            writeSeq.incrementAndGet()
        }
        val appContext = context.applicationContext
        writer.execute {
            if (seq != writeSeq.get()) return@execute
            val latest = synchronized(lock) { _snapshot.value }
            runCatching {
                prefs(appContext).edit().putString(KEY_SNAPSHOT, encode(latest)).apply()
            }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun encode(snapshot: EvidenceSnapshot): String = JSONObject()
        .put("listenerConnectedAtMs", snapshot.listenerConnectedAtMs)
        .put("listenerDisconnectedAtMs", snapshot.listenerDisconnectedAtMs)
        .put("listenerCallbackAtMs", snapshot.listenerCallbackAtMs)
        .put("captureAllowedAtMs", snapshot.captureAllowedAtMs)
        .put("captureQueuedAtMs", snapshot.captureQueuedAtMs)
        .put("capturePackage", snapshot.capturePackage)
        .put("captureLabel", snapshot.captureLabel)
        .put("sendAttemptAtMs", snapshot.sendAttemptAtMs)
        .put("sendSuccessAtMs", snapshot.sendSuccessAtMs)
        .put("sendSuccessChannel", snapshot.sendSuccessChannel)
        .put("sendSuccessTarget", snapshot.sendSuccessTarget)
        .put("sendFailureAtMs", snapshot.sendFailureAtMs)
        .put("sendFailureCode", snapshot.sendFailureCode)
        .put("sendFailureArabic", snapshot.sendFailureArabic)
        .put("consecutiveSendFailures", snapshot.consecutiveSendFailures)
        .put("drainAtMs", snapshot.drainAtMs)
        .put("drainProgressAtMs", snapshot.drainProgressAtMs)
        .put("selfTestAtMs", snapshot.selfTestAtMs)
        .put("selfTestPassed", snapshot.selfTestPassed)
        .put("selfTestFailedStage", snapshot.selfTestFailedStage)
        .toString()

    fun decode(raw: String): EvidenceSnapshot {
        if (raw.isBlank()) return EvidenceSnapshot()
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return EvidenceSnapshot()
        return EvidenceSnapshot(
            listenerConnectedAtMs = json.optLong("listenerConnectedAtMs", 0L),
            listenerDisconnectedAtMs = json.optLong("listenerDisconnectedAtMs", 0L),
            listenerCallbackAtMs = json.optLong("listenerCallbackAtMs", 0L),
            captureAllowedAtMs = json.optLong("captureAllowedAtMs", 0L),
            captureQueuedAtMs = json.optLong("captureQueuedAtMs", 0L),
            capturePackage = json.optString("capturePackage"),
            captureLabel = json.optString("captureLabel"),
            sendAttemptAtMs = json.optLong("sendAttemptAtMs", 0L),
            sendSuccessAtMs = json.optLong("sendSuccessAtMs", 0L),
            sendSuccessChannel = json.optString("sendSuccessChannel"),
            sendSuccessTarget = json.optString("sendSuccessTarget"),
            sendFailureAtMs = json.optLong("sendFailureAtMs", 0L),
            sendFailureCode = json.optString("sendFailureCode"),
            sendFailureArabic = json.optString("sendFailureArabic"),
            consecutiveSendFailures = json.optInt("consecutiveSendFailures", 0),
            drainAtMs = json.optLong("drainAtMs", 0L),
            drainProgressAtMs = json.optLong("drainProgressAtMs", 0L),
            selfTestAtMs = json.optLong("selfTestAtMs", 0L),
            selfTestPassed = json.optBoolean("selfTestPassed", false),
            selfTestFailedStage = json.optString("selfTestFailedStage")
        )
    }
}
