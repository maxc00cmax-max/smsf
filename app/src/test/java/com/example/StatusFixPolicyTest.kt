package com.example

import com.example.sms.ProofState
import com.example.sms.ProofVerdict
import com.example.sms.ReadinessFixTarget
import com.example.sms.ReadinessIssue
import com.example.sms.ReadinessSeverity
import com.example.ui.user.CapabilityDisplay
import com.example.ui.user.StatusFixPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A tapped status line owes three things: what is in the way, why the message did not go out
 * because of it, and the one step that clears it. These tests hold the policy to the rule that the
 * dialog never invents a cause: every sentence it shows is one the row already carries.
 */
class StatusFixPolicyTest {

    private fun issue(
        id: String = "notification_access_revoked",
        title: String = "إذن الإشعارات مسحوب",
        detail: String = "أندرويد سحب إذن قراءة الإشعارات، فمفيش التقاط بيحصل.",
        target: ReadinessFixTarget = ReadinessFixTarget.OPEN_NOTIFICATION_ACCESS,
        fixLabel: String = "افتح إعدادات الإشعارات"
    ) = ReadinessIssue(
        id = id,
        titleArabic = title,
        detailArabic = detail,
        severity = ReadinessSeverity.CRITICAL,
        fixLabelArabic = fixLabel,
        fixTarget = target
    )

    @Test
    fun `a row with a repair explains the cause with the row's own words and offers the repair`() {
        val fix = StatusFixPolicy.forIssue(issue())

        assertTrue(fix.clickable)
        assertEquals("إذن الإشعارات مسحوب", fix.title)
        assertEquals("أندرويد سحب إذن قراءة الإشعارات، فمفيش التقاط بيحصل.", fix.cause)
        assertEquals("افتح إعدادات الإشعارات", fix.suggestion)
    }

    @Test
    fun `a row with no repair is not clickable and says why`() {
        val fix = StatusFixPolicy.forIssue(
            issue(
                id = "waiting_for_message",
                title = "مستني أول رسالة",
                detail = "مفيش رسالة وصلت لسه عشان يتقاس عليها.",
                target = ReadinessFixTarget.NONE,
                fixLabel = "تحديث"
            )
        )

        assertFalse(fix.clickable)
        assertEquals("مفيش رسالة وصلت لسه عشان يتقاس عليها.", fix.cause)
        assertEquals(StatusFixPolicy.NO_ACTION_SUFFIX, fix.suggestion)
    }

    @Test
    fun `a blocked capability carries the pipeline's reason, not a second explanation`() {
        val reason = "الإذن مسحوب — الالتقاط متوقف"
        val fix = StatusFixPolicy.forCapability("الإشعارات", reason, CapabilityDisplay.BLOCKED)

        assertTrue(fix.clickable)
        assertEquals(reason, fix.cause)
        assertEquals(StatusFixPolicy.ACTION_SUFFIX, fix.suggestion)
    }

    @Test
    fun `a switched-off capability has nothing to tap`() {
        val fix = StatusFixPolicy.forCapability("الإشعارات", "مقفول", CapabilityDisplay.OFF)

        assertFalse(fix.clickable)
        assertTrue(fix.suggestion.contains("المفتاح"))
    }

    @Test
    fun `an unproven capability points at the check that produces proof`() {
        val fix = StatusFixPolicy.forCapability("تليجرام", "مفيش دليل بعد", CapabilityDisplay.UNPROVEN)

        assertTrue(fix.clickable)
        assertTrue(fix.suggestion.contains("الفحص"))
    }

    @Test
    fun `a proven capability has nothing to tap`() {
        val fix = StatusFixPolicy.forCapability("تليجرام", "شغال ومُثبت", CapabilityDisplay.PROVEN)

        assertFalse(fix.clickable)
    }

    @Test
    fun `the evidence card explains what is missing and offers the check`() {
        val capture = ProofVerdict(ProofState.UNKNOWN, "لا يوجد التقاط", "لم يُسجَّل أي التقاط حديث.")
        val delivery = ProofVerdict(ProofState.UNKNOWN, "لا يوجد إرسال", "لم تُسجَّل أي محاولة إرسال.")

        val fix = StatusFixPolicy.forEvidence(ProofState.UNKNOWN, capture, delivery)

        assertTrue(fix.clickable)
        assertTrue(fix.cause.contains("لم يُسجَّل أي التقاط حديث."))
        assertTrue(fix.cause.contains("لم تُسجَّل أي محاولة إرسال."))
        assertTrue(fix.suggestion.contains("الفحص"))
    }

    @Test
    fun `proven evidence has nothing to tap`() {
        val proven = ProofVerdict(ProofState.PROVEN, "مُثبت", "آخر رسالة وصلت.")
        val fix = StatusFixPolicy.forEvidence(ProofState.PROVEN, proven, proven)

        assertFalse(fix.clickable)
    }
}
