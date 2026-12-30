package com.example.sms

import android.content.Context
import com.example.HisnApplication
import com.example.data.LicenseSessionState

/**
 * The app's own state, said out loud on the phone.
 *
 * A failed message is one thing; a pipeline that has quietly lost its network, its service, its
 * listener or a permission is another, and the second is what she asked to hear about even while the
 * app still looks connected. So the states are named, compared with the last known state, and only a
 * change is announced - one notification, coalesced when several things break at once, and a
 * recovery line when it comes back.
 */
object HealthStateWatch {

    enum class Signal(val labelArabic: String) {
        DELIVERY_HELD("رسائل لم تُسلّم"),
        NETWORK_DOWN("الإنترنت مقطوع"),
        SERVICE_DOWN("خدمة التحويل متوقفة"),
        LISTENER_DOWN("خدمة الإشعارات غير متصلة"),
        PERMISSION_LOST("صلاحية مفقودة"),
        BOT_SILENT("البوت مش بيرد"),
        FORWARDING_OFF("التحويل متوقف")
    }

    data class Input(
        val forwardingEnabled: Boolean,
        val heldCount: Int,
        val heldReason: String,
        val internetAvailable: Boolean,
        val serviceRunning: Boolean,
        val listenerConnected: Boolean,
        val notificationSourceEnabled: Boolean,
        val missingPermissionArabic: String,
        val lastDeliveryFailureArabic: String
    )

    data class State(val signals: Set<Signal>, val reasons: Map<Signal, String>) {
        val isHealthy: Boolean get() = signals.isEmpty()

        fun text(): String = signals.joinToString("، ") { it.labelArabic }
    }

    /** Which signals are true right now. Pure, so every combination is tested without a phone. */
    fun evaluate(input: Input): State {
        if (!input.forwardingEnabled) {
            // Silence here was the worst of the states: messages keep being captured and nothing will
            // ever send them. It says so, in the same words the card and the alert use.
            return State(
                setOf(Signal.FORWARDING_OFF),
                mapOf(Signal.FORWARDING_OFF to "التحويل متوقف — الرسائل بتتجمع ومش هتتبعت")
            )
        }
        val reasons = mutableMapOf<Signal, String>()
        if (input.heldCount > 0) {
            // "${...}": "$input.heldCount" prints the whole data class, not the number. That is the
            // debug text she saw in her notification.
            val count = input.heldCount
            reasons[Signal.DELIVERY_HELD] =
                "$count رسالة معلّقة" + if (input.heldReason.isBlank()) "" else " • ${input.heldReason}"
        }
        if (!input.internetAvailable) reasons[Signal.NETWORK_DOWN] = "مفيش اتصال بالإنترنت"
        if (!input.serviceRunning) reasons[Signal.SERVICE_DOWN] = "خدمة التحويل مش شغالة"
        if (input.notificationSourceEnabled && !input.listenerConnected) {
            reasons[Signal.LISTENER_DOWN] = "الإذن مفعّل لكن الخدمة مش مربوطة"
        }
        if (input.missingPermissionArabic.isNotBlank()) {
            reasons[Signal.PERMISSION_LOST] = input.missingPermissionArabic
        }
        if (input.lastDeliveryFailureArabic.isNotBlank()) {
            reasons[Signal.BOT_SILENT] = input.lastDeliveryFailureArabic
        }
        return State(reasons.keys.toSet(), reasons)
    }

    /** What changed since the last look. Empty added and removed means say nothing. */
    fun change(previous: Set<Signal>, next: Set<Signal>): Pair<Set<Signal>, Set<Signal>> =
        (next - previous) to (previous - next)

    fun titleArabic(added: Set<Signal>): String = when {
        added.isEmpty() -> "حالة التطبيق اتغيرت"
        added.size == 1 -> added.first().labelArabic
        else -> "أكثر من خلل في التطبيق (${added.size})"
    }

    fun bodyArabic(state: State, added: Set<Signal>, timeLabel: String): String = buildString {
        if (added.isNotEmpty()) {
            append("بدأ الآن: ")
            append(added.joinToString("، ") { it.labelArabic })
        } else {
            append("الحالة الحالية: ")
            append(state.text())
        }
        state.reasons.values.filter { it.isNotBlank() }.take(3).forEach { append("\n• ").append(it) }
        if (timeLabel.isNotBlank()) append("\nالوقت: ").append(timeLabel)
    }

    fun recoveryArabic(removed: Set<Signal>, timeLabel: String): String = buildString {
        append("رجعت طبيعية: ")
        append(removed.joinToString("، ") { it.labelArabic })
        if (timeLabel.isNotBlank()) append("\nالوقت: ").append(timeLabel)
    }

    private const val PREFS_NAME = "hisn_health_watch"
    private const val KEY_SIGNALS = "last_signals"

    fun lastSignals(context: Context): Set<Signal> =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SIGNALS, "").orEmpty()
            .split(",")
            .mapNotNull { name -> Signal.entries.firstOrNull { it.name == name } }
            .toSet()

    fun saveSignals(context: Context, signals: Set<Signal>) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SIGNALS, signals.joinToString(",") { it.name })
            .apply()
    }

    /**
     * Looks at the real state, compares it with the last look, and says only what changed.
     *
     * Called from the service loop and after every drain, so a drop is noticed within a minute and a
     * recovery is announced the moment it happens.
     */
    suspend fun check(context: Context, nowMs: Long = System.currentTimeMillis()): State? {
        val app = context.applicationContext as? HisnApplication ?: return null
        val config = runCatching { app.securityRepository.getForwardingConfig() }.getOrNull() ?: return null
        val perms = runCatching { PermissionsHelper.getSnapshot(context) }.getOrNull()
        val license = runCatching { app.securityRepository.evaluateActiveLicense() }.getOrNull()
        val held = runCatching { StuckQueueAlert.inspect(app.database.smsDispatchDao(), nowMs) }.getOrNull()
        val evidence = EvidenceLedger.snapshot(context)
        val missingPermission = when {
            perms == null -> ""
            config.smsForwardingEnabled && !perms.receiveSms -> "صلاحية استقبال SMS غير ممنوحة"
            config.smsForwardingEnabled && !perms.readSms -> "صلاحية قراءة SMS غير ممنوحة"
            config.notificationForwardingEnabled && !perms.notificationAccessGranted ->
                "إذن قراءة الإشعارات غير مفعّل"
            config.channelSelection.usesSms && !perms.sendSms -> "صلاحية إرسال SMS غير ممنوحة"
            else -> ""
        }
        val lastFailure = if (evidence.sendFailureAtMs > evidence.sendSuccessAtMs) {
            evidence.sendFailureArabic
        } else {
            ""
        }
        val state = evaluate(
            Input(
                forwardingEnabled = config.isForwardingEnabled && license is LicenseSessionState.ActiveUser,
                heldCount = held?.count ?: 0,
                heldReason = held?.reasonArabic.orEmpty(),
                internetAvailable = runCatching {
                    com.example.core.NetworkTruth.read(context).connected
                }.getOrDefault(true),
                serviceRunning = SmsForwardService.isRunning.value,
                listenerConnected = NotificationRelayService.isEffectivelyConnected(),
                notificationSourceEnabled = config.notificationForwardingEnabled,
                missingPermissionArabic = missingPermission,
                lastDeliveryFailureArabic = lastFailure
            )
        )
        val previous = lastSignals(context)
        val (added, removed) = change(previous, state.signals)
        if (added.isEmpty() && removed.isEmpty()) return state
        saveSignals(context, state.signals)
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(nowMs))
        when {
            state.isHealthy && removed.isNotEmpty() ->
                FailureAlertNotifier.postMessage(context, "التطبيق رجع طبيعي", recoveryArabic(removed, time), nowMs)
            state.isHealthy -> Unit
            else -> FailureAlertNotifier.postMessage(
                context,
                titleArabic(added),
                bodyArabic(state, added, time),
                nowMs
            )
        }
        val criticalTransition = (added + removed).any {
            it == Signal.SERVICE_DOWN || it == Signal.LISTENER_DOWN || it == Signal.PERMISSION_LOST
        }
        if (criticalTransition && config.isForwardingEnabled) {
            runCatching { AppHealthReporter.notifyIfHealthChanged(context) }
        }
        if (!state.isHealthy) {
            DiagnosticsReporter.report("health_watch", IllegalStateException(state.signals.joinToString(",") { it.name }))
        }
        return state
    }
}
