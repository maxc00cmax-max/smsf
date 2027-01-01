package com.example

import com.example.data.DispatchStatus
import com.example.sms.HeldCapturePresenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldCapturePresenterTest {

    @Test
    fun `isHeldCapture separates held notifications from real delivery failures`() {
        assertTrue(HeldCapturePresenter.isHeldCapture(DispatchStatus.FAILED, "no_destination"))
        assertTrue(HeldCapturePresenter.isHeldCapture(DispatchStatus.FAILED, "no_destination:com.bank.app"))
        assertTrue(HeldCapturePresenter.isHeldCapture(DispatchStatus.FAILED, "destination_muted:com.whatsapp"))
        assertTrue(HeldCapturePresenter.isHeldCapture(DispatchStatus.FAILED, "no_matching_destination:com.vodafone.cash"))
        assertTrue(HeldCapturePresenter.isHeldCapture(DispatchStatus.FAILED, "capture_off"))

        assertFalse(HeldCapturePresenter.isHeldCapture(DispatchStatus.FAILED, "خطأ في الاتصال بتليجرام"))
        assertFalse(HeldCapturePresenter.isHeldCapture(DispatchStatus.FAILED, null))
        assertFalse(HeldCapturePresenter.isHeldCapture(DispatchStatus.DELIVERED, "no_destination"))
        assertFalse(HeldCapturePresenter.isHeldCapture(DispatchStatus.PENDING, "no_destination:com.bank.app"))
    }

    @Test
    fun `arabicReason converts raw held codes and keeps package suffix readable`() {
        val noDest = HeldCapturePresenter.arabicReason("no_destination:com.bank.app")
        assertTrue(noDest.contains("محتجز"))
        assertTrue(noDest.contains("com.bank.app"))
        assertFalse(noDest.contains("no_destination"))

        val muted = HeldCapturePresenter.arabicReason("destination_muted")
        assertTrue(muted.contains("محتجز"))
        assertFalse(muted.contains("destination_muted"))

        val noMatch = HeldCapturePresenter.arabicReason("no_matching_destination:com.whatsapp")
        assertTrue(noMatch.contains("فلتر"))
        assertTrue(noMatch.contains("com.whatsapp"))

        val captureOff = HeldCapturePresenter.arabicReason("capture_off")
        assertTrue(captureOff.contains("محتجز"))
        assertFalse(captureOff.contains("capture_off"))
    }

    @Test
    fun `arabicReason and captureDetailArabic preserve already localized messages`() {
        val richArabic = "بوت البنك: فلتر التطبيقات بتاعها بيسمح بـ: com.bank.app — والتطبيق ده مش فيه"
        assertEquals(richArabic, HeldCapturePresenter.arabicReason(richArabic))
        assertEquals(richArabic, HeldCapturePresenter.captureDetailArabic(richArabic))
        assertEquals("", HeldCapturePresenter.arabicReason("   "))
        assertTrue(HeldCapturePresenter.captureDetailArabic("no_destination").contains("محتجز"))
    }
}
