package com.example

import com.example.data.DispatchStatus
import com.example.data.DispatchStatusLabel
import com.example.sms.AttemptOutcome
import com.example.sms.DispatchOrdering
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the shop sees, and what order the queue drains in.
 *
 * The log used to fall through to "فشل" for any status it did not recognise, so a message waiting
 * for the network read as a failure. And a message that was coming back for another attempt did not
 * hold the ones behind it, so a phone that lost signal for an hour received the shop's messages out
 * of order once it came back.
 */
class SmsQueueStateTest {

    @Test
    fun everyStatusHasItsOwnArabicLine() {
        assertEquals("في الانتظار", DispatchStatusLabel.arabic(DispatchStatus.PENDING))
        assertEquals("جاري الإرسال", DispatchStatusLabel.arabic(DispatchStatus.SENDING))
        assertEquals("أُرسلت", DispatchStatusLabel.arabic(DispatchStatus.SENT))
        assertEquals("مُسلّمة", DispatchStatusLabel.arabic(DispatchStatus.DELIVERED))
        assertEquals("إعادة محاولة (2)", DispatchStatusLabel.arabic(DispatchStatus.RETRY_SCHEDULED, retryCount = 2))
        assertEquals("بانتظار عودة الشبكة", DispatchStatusLabel.arabic(DispatchStatus.DEFERRED))
        assertEquals(
            "تعذر تأكيد الإرسال — راجع المحادثة قبل الإعادة",
            DispatchStatusLabel.arabic(DispatchStatus.SENT_UNCONFIRMED)
        )
        assertEquals("فشلت", DispatchStatusLabel.arabic(DispatchStatus.FAILED))
    }

    @Test
    fun aStatusTheAppDoesNotKnowIsNeverCalledAFailure() {
        assertEquals("حالة غير معروفة", DispatchStatusLabel.arabic("SOMETHING_NEW"))
    }

    @Test
    fun aWaitingOrUnconfirmedMessageIsNotCalledDone() {
        assertTrue(DispatchStatusLabel.isInFlight(DispatchStatus.PENDING))
        assertTrue(DispatchStatusLabel.isInFlight(DispatchStatus.SENDING))
        assertTrue(DispatchStatusLabel.isInFlight(DispatchStatus.RETRY_SCHEDULED))
        assertTrue(DispatchStatusLabel.isInFlight(DispatchStatus.DEFERRED))
        assertFalse(DispatchStatusLabel.isInFlight(DispatchStatus.DELIVERED))
        assertFalse(DispatchStatusLabel.isInFlight(DispatchStatus.FAILED))
        assertFalse(DispatchStatusLabel.isInFlight(DispatchStatus.SENT_UNCONFIRMED))
    }

    @Test
    fun onlyFailedScheduledAndUnconfirmedRowsOfferARetry() {
        assertTrue(DispatchStatusLabel.canRetry(DispatchStatus.FAILED))
        assertTrue(DispatchStatusLabel.canRetry(DispatchStatus.RETRY_SCHEDULED))
        assertFalse(DispatchStatusLabel.canRetry(DispatchStatus.DEFERRED))
        assertFalse(DispatchStatusLabel.canRetry(DispatchStatus.DELIVERED))
        // An unconfirmed send may have arrived. The app must not resend it by itself, but leaving it
        // with no way forward was the defect: she decides, after checking the chat.
        assertTrue(DispatchStatusLabel.canRetry(DispatchStatus.SENT_UNCONFIRMED))
    }

    @Test
    fun aMessageComingBackHoldsTheQueueBehindIt() {
        assertTrue(DispatchOrdering.blocksFollowing(AttemptOutcome.RETRY_LATER))
        assertTrue(DispatchOrdering.blocksFollowing(AttemptOutcome.DEFERRED))
    }

    @Test
    fun aFinishedMessageNeverBlocksTheQueue() {
        assertFalse(DispatchOrdering.blocksFollowing(AttemptOutcome.SENT))
        assertFalse(DispatchOrdering.blocksFollowing(AttemptOutcome.FAILED))
    }
}
