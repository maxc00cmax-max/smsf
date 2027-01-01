package com.example.sms

import com.example.data.DispatchStatus

/**
 * Turns held-capture technical reason codes into calm, plain Arabic for the Logs and Settings UI,
 * and cleanly distinguishes held notifications (waiting for a destination/filter) from real failures.
 */
object HeldCapturePresenter {

    val HELD_CODES: Set<String> = setOf(
        "no_destination",
        "destination_muted",
        "no_matching_destination",
        "capture_off"
    )

    fun reasonCodeOf(raw: String?): String =
        raw.orEmpty().substringBefore(':').trim()

    fun packageOf(raw: String?): String =
        raw.orEmpty().substringAfter(':', "").trim()

    fun isHeldCode(raw: String?): Boolean =
        reasonCodeOf(raw) in HELD_CODES

    /** True when a FAILED row is actually a captured notification held waiting for config repair. */
    fun isHeldCapture(status: String, errorReason: String?): Boolean =
        status == DispatchStatus.FAILED && isHeldCode(errorReason)

    /**
     * Converts raw held-capture codes (with optional `:package` suffix) into clear Arabic.
     * Any other text (already localized) is returned untouched.
     */
    fun arabicReason(raw: String?): String {
        val trimmed = raw.orEmpty().trim()
        if (trimmed.isBlank()) return ""
        val code = reasonCodeOf(trimmed)
        val pkg = packageOf(trimmed)
        val sourceSuffix = if (pkg.isNotBlank()) " ($pkg)" else ""
        return when (code) {
            "no_destination" ->
                "محتجز$sourceSuffix: لا توجد وجهة إرسال جاهزة الآن — سيُرسل تلقائياً فور تفعيل بوت تليجرام أو وجهة."
            "destination_muted" ->
                "محتجز$sourceSuffix: استقبال الإشعارات متوقف على الوجهة الحالية — سيُرسل تلقائياً عند تفعيله."
            "no_matching_destination" ->
                "محتجز$sourceSuffix: لم يطابق أي فلتر بوت حالياً — سيُرسل تلقائياً عند تعديل الفلتر أو إضافة بوت عام."
            "capture_off" ->
                "محتجز$sourceSuffix: التقاط الإشعارات متوقف حالياً — سيُرسل تلقائياً عند إعادة تشغيله."
            else -> trimmed
        }
    }

    /** Formats [CaptureDecision.detail] without hiding rich Arabic refusal messages. */
    fun captureDetailArabic(detail: String): String {
        val trimmed = detail.trim()
        if (trimmed.isBlank()) return ""
        return if (isHeldCode(trimmed)) arabicReason(trimmed) else trimmed
    }
}
