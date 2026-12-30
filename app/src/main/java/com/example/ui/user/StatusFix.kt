package com.example.ui.user

import com.example.sms.ProofState
import com.example.sms.ProofVerdict
import com.example.sms.ReadinessFixTarget
import com.example.sms.ReadinessIssue

/**
 * What one status line says when the shop taps it: what is in the way, why the message did not go
 * out because of it, and the one step that clears it.
 *
 * Every field is built from data the screen is already showing. Nothing here invents a cause: the
 * [cause] is the same sentence the row carries, and [suggestion] is either the row's own fix label
 * or the honest "there is nothing to tap" line. A row that has no fix is not clickable, and it
 * still says why.
 */
data class StatusFix(
    val title: String,
    val cause: String,
    val suggestion: String,
    val hasAction: Boolean
) {
    val clickable: Boolean get() = hasAction
}

object StatusFixPolicy {

    /** Shown on a line that has no one-tap repair, so the silence is explained. */
    const val NO_ACTION_SUFFIX = "مفيش إصلاح بنقرة للحالة دي — السطر بيقول السبب بس."

    /** The repair that follows the explanation, when the row has one. */
    const val ACTION_SUFFIX = "اضغط «إصلاح» وهيفتح مكان الإصلاح المناسب للحالة دي."

    fun forIssue(issue: ReadinessIssue): StatusFix {
        val actionable = issue.fixTarget != ReadinessFixTarget.NONE
        return StatusFix(
            title = issue.titleArabic,
            cause = issue.detailArabic,
            suggestion = if (actionable) issue.fixLabelArabic else NO_ACTION_SUFFIX,
            hasAction = actionable
        )
    }

    /**
     * A capability row: the cause is the row's own status line, which is the reason the pipeline
     * gave, not a second explanation written next to it.
     */
    fun forCapability(
        label: String,
        statusText: String,
        display: CapabilityDisplay
    ): StatusFix {
        val actionable = display == CapabilityDisplay.BLOCKED || display == CapabilityDisplay.UNPROVEN
        return when (display) {
            CapabilityDisplay.OFF -> StatusFix(
                title = label,
                cause = statusText,
                suggestion = "المفتاح مقفول من عندك. شغّله من المفتاح اللي جنب السطر، وبعدها الحالة هتتحدّث لوحدها.",
                hasAction = false
            )
            CapabilityDisplay.BLOCKED -> StatusFix(
                title = label,
                cause = statusText,
                suggestion = ACTION_SUFFIX,
                hasAction = true
            )
            CapabilityDisplay.UNPROVEN -> StatusFix(
                title = label,
                cause = statusText,
                suggestion = "مفيش دليل إنها اشتغلت لسه. شغّل الفحص الشامل من كارت «الدليل» — هو اللي بيبعت رسالة تجريبية ويقرأ النتيجة.",
                hasAction = true
            )
            CapabilityDisplay.PROVEN -> StatusFix(
                title = label,
                cause = statusText,
                suggestion = "شغالة ومُثبتة — مفيش حاجة تتعمل.",
                hasAction = false
            )
        }
    }

    /**
     * The evidence card. "No proof yet" is not a failure and has no system screen behind it, so the
     * tap runs the one thing that produces proof: the full check.
     */
    fun forEvidence(
        overall: ProofState,
        capture: ProofVerdict,
        delivery: ProofVerdict
    ): StatusFix {
        val cause = when {
            capture.detailArabic.isNotBlank() && delivery.detailArabic.isNotBlank() ->
                "الالتقاط: ${capture.detailArabic} — الإرسال: ${delivery.detailArabic}"
            delivery.detailArabic.isNotBlank() -> "الإرسال: ${delivery.detailArabic}"
            capture.detailArabic.isNotBlank() -> "الالتقاط: ${capture.detailArabic}"
            else -> "مفيش تسجيل لعملية التقاط أو إرسال لسه."
        }
        return when (overall) {
            ProofState.PROVEN -> StatusFix(
                title = "الالتقاط والإرسال مُثبتان",
                cause = cause,
                suggestion = "مفيش حاجة تتعمل.",
                hasAction = false
            )
            ProofState.FAILED -> StatusFix(
                title = "هناك فشل مؤكد في المسار",
                cause = cause,
                suggestion = "شغّل الفحص الشامل عشان يجدد المحاولة، وشوف التحذير اللي تحت عشان تعرف مكان الإصلاح.",
                hasAction = true
            )
            ProofState.STALE, ProofState.UNKNOWN -> StatusFix(
                title = if (overall == ProofState.STALE) "لا يوجد دليل حديث" else "لا يوجد دليل بعد",
                cause = cause,
                suggestion = "شغّل الفحص الشامل — بيبعت رسالة تجريبية حقيقية ويقرأ نتيجتها، وساعتها السطر يتحول لدليل.",
                hasAction = true
            )
        }
    }
}
