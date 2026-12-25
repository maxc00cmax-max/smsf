package com.example.ui.user

/**
 * The four things this app can do, each with the one question the shop owner actually asks:
 * is it on, and if it is on, will it work right now?
 *
 * Every capability has at least two independent conditions (a switch, a system permission, a
 * verified rule, a ready destination), and today they are scattered across the settings sections.
 * A shop whose notifications silently stopped had no single place that said "on, but blocked,
 * because notification access was revoked".
 */
enum class Capability {
    NOTIFICATIONS,
    SMS_INBOX,
    TELEGRAM,
    SMS_DELIVERY
}

data class CapabilityState(
    val capability: Capability,
    val enabled: Boolean,
    val ready: Boolean,
    val blockingReason: String?
) {
    val needsAttention: Boolean get() = enabled && !ready
}

object CapabilityStatusPolicy {

    fun notifications(
        captureEnabled: Boolean,
        listenerConnected: Boolean,
        selectedApps: Set<String>,
        ruleVerified: Boolean,
        destinationReady: Boolean,
        captureAll: Boolean = false,
        accessGranted: Boolean = listenerConnected,
        hasScope: Boolean = captureAll || selectedApps.isNotEmpty(),
        forwardingEnabled: Boolean = true
    ): CapabilityState = evaluate(
        Capability.NOTIFICATIONS,
        enabled = captureEnabled,
        checks = listOf(
            !accessGranted to "لم يُمنح إذن قراءة الإشعارات",
            !listenerConnected to "الإذن مفعّل لكن خدمة الإشعارات منفصلة — اضغط إصلاح لإعادة الربط",
            (!captureAll && selectedApps.isEmpty()) to "لم تختر أي تطبيق لقراءة إشعاراته",
            !hasScope to "حدد كلمة مفتاحية أو فعّل كل الإشعارات من التطبيق",
            !ruleVerified to "قاعدة الإشعارات غير مختبرة",
            !forwardingEnabled to "خدمة التحويل الرئيسية متوقفة",
            !destinationReady to "رقم الهدف أو قناة الإرسال غير جاهزة"
        )
    )

    fun smsInbox(
        forwardingEnabled: Boolean,
        smsEnabled: Boolean,
        canReadSms: Boolean,
        canReceiveSms: Boolean,
        ruleVerified: Boolean,
        destinationReady: Boolean,
        hasSmsTarget: Boolean = true
    ): CapabilityState = evaluate(
        Capability.SMS_INBOX,
        enabled = smsEnabled,
        checks = listOf(
            !canReceiveSms to "لم يُمنح إذن استقبال الرسائل",
            !canReadSms to "لم يُمنح إذن قراءة الرسائل — لا يمكن التقاط ما فات",
            !hasSmsTarget to "لم يتم تحديد مرسل أو صندوق SMS",
            !ruleVerified to "قاعدة الرسائل غير مختبرة",
            !forwardingEnabled to "خدمة التحويل الرئيسية متوقفة",
            !destinationReady to "رقم الهدف أو قناة الإرسال غير جاهزة"
        )
    )

    fun telegram(
        forwardingEnabled: Boolean,
        connected: Boolean,
        destinationReady: Boolean,
        telegramSelected: Boolean = forwardingEnabled && connected,
        hasActiveRoute: Boolean = connected,
        internetAvailable: Boolean = true,
        backgroundDataAllowed: Boolean = true,
        serviceRunning: Boolean = true,
        lastTelegramError: String? = null
    ): CapabilityState = evaluate(
        Capability.TELEGRAM,
        enabled = telegramSelected,
        checks = listOf(
            !connected to "لم يتم ربط بوت تليجرام — اضغط إصلاح لإضافته",
            !hasActiveRoute to "البوت مفعّل لكن استقبال SMS والإشعارات مغلق له",
            !internetAvailable to "لا يوجد اتصال بالإنترنت — لن تصل الرسائل لتليجرام الآن",
            !backgroundDataAllowed to "البيانات في الخلفية مقيدة — قد يتأخر الإرسال عند قفل الشاشة",
            !forwardingEnabled to "خدمة التحويل الرئيسية متوقفة",
            !serviceRunning to "خدمة التحويل في الخلفية متوقفة — اضغط إصلاح لإعادة التشغيل",
            !destinationReady to "وجهة تليجرام غير جاهزة",
            !lastTelegramError.isNullOrBlank() to "آخر إرسال لتليجرام فشل: ${lastTelegramError?.trim()}"
        )
    )

    fun smsDelivery(
        forwardingEnabled: Boolean,
        canSendSms: Boolean,
        targetVerified: Boolean,
        destinationReady: Boolean,
        smsSelected: Boolean = forwardingEnabled,
        smsDestinationEnabled: Boolean = targetVerified
    ): CapabilityState = evaluate(
        Capability.SMS_DELIVERY,
        enabled = smsSelected,
        checks = listOf(
            !canSendSms to "لم يُمنح إذن إرسال الرسائل",
            !targetVerified to "رقم الهدف غير مُتحقق منه",
            !smsDestinationEnabled to "وجهة SMS معطّلة من صفحة الوجهات",
            !forwardingEnabled to "خدمة التحويل الرئيسية متوقفة",
            !destinationReady to "رقم الهدف أو قناة الإرسال غير جاهزة"
        )
    )

    /** The first blocking reason wins: fixing the top one usually reveals the next. */
    private fun evaluate(
        capability: Capability,
        enabled: Boolean,
        checks: List<Pair<Boolean, String>>
    ): CapabilityState {
        val blocking = checks.firstOrNull { it.first }?.second
        return CapabilityState(
            capability = capability,
            enabled = enabled,
            ready = enabled && blocking == null,
            blockingReason = blocking
        )
    }
}
