package com.example.sms

/**
 * Why a captured notification did or did not go out.
 *
 * Every notification the listener is allowed to read ends in exactly one of these, and the reason is
 * kept so a shop can see what happened instead of guessing. A silent drop is the one outcome this
 * list exists to make impossible.
 */
enum class CaptureOutcome {
    FORWARDED,
    NOT_MATCHED,
    NO_TEXT,
    GROUP_SUMMARY_SKIPPED,
    ONGOING_SKIPPED,
    SOURCE_OFF,
    RULE_NOT_VERIFIED,
    DESTINATION_NOT_READY,
    /** Every destination has notifications switched off. Held, not refused. */
    DESTINATION_MUTED,
    /** The app is not in the capture policy, so its notification was never read. */
    OUTSIDE_CAPTURE_POLICY,
    LICENSE_INACTIVE,
    SECURITY_BLOCKED,
    DUPLICATE_RECENT,
    DUPLICATE_OF_SMS,
    BACKGROUND_SERVICE_SKIPPED,
    CAPTURE_ERROR
}

data class CaptureDecision(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val outcome: CaptureOutcome,
    val detail: String,
    val timestampMs: Long,
    /** The text that would have gone out, kept for the rows the user's own filter refused. */
    val body: String = ""
) {

    val forwarded: Boolean get() = outcome == CaptureOutcome.FORWARDED

    /** The reason in the words the shop reads, so the log needs no second translation step. */
    fun reasonArabic(): String = when (outcome) {
        CaptureOutcome.FORWARDED -> "خرج للطابور — بانتظار تأكيد الإرسال"
        CaptureOutcome.NOT_MATCHED -> "محتجزة: مفيش بوت فلتره طابق الإشعار — التفاصيل تحت"
        CaptureOutcome.NO_TEXT -> "إشعار بلا نص مقروء"
        CaptureOutcome.GROUP_SUMMARY_SKIPPED -> "ملخص مجموعة، وصل محتواه قبله"
        CaptureOutcome.ONGOING_SKIPPED -> "إشعار مستمر والتقاطها متوقف"
        CaptureOutcome.SOURCE_OFF -> "توجيه الإشعارات متوقف"
        CaptureOutcome.RULE_NOT_VERIFIED -> "قاعدة الإشعارات غير مختبرة"
        CaptureOutcome.DESTINATION_NOT_READY -> "محتجزة: مفيش وجهة جاهزة — هتتحول لوحدها لما وجهة تجهز"
        CaptureOutcome.DESTINATION_MUTED -> "محتجزة: الوجهة مقفول عليها استقبال الإشعارات — هتتحول لما يتفتح"
        CaptureOutcome.OUTSIDE_CAPTURE_POLICY -> "التطبيق بره سياسة الالتقاط، فإشعاره ماتقرأش"
        CaptureOutcome.LICENSE_INACTIVE -> "الترخيص غير مفعّل"
        CaptureOutcome.SECURITY_BLOCKED -> "تم إيقافه: بيئة غير آمنة"
        CaptureOutcome.DUPLICATE_RECENT -> "مكرر خلال آخر ٣٠ ثانية"
        CaptureOutcome.DUPLICATE_OF_SMS -> "مكرر من رسالة SMS"
        CaptureOutcome.BACKGROUND_SERVICE_SKIPPED -> "إشعار خدمة في الخلفية، لم يُحوّل"
        CaptureOutcome.CAPTURE_ERROR -> "خطأ غير متوقع أثناء التقاط الإشعار"
    }
}
