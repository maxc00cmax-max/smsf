package com.example.core

import com.example.data.DispatchStatus
import com.example.sms.ResendPlan
import com.example.sms.SmsFailureNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Undelivered messages go out in capture order and carrier code 0 is explained as retryable. */
class EndpointAndOrderTest {

    @Test
    fun undeliveredMessagesGoOutOldestFirst() {
        val ordered = ResendPlan.order(
            listOf(
                ResendPlan.Row(3, 300L, DispatchStatus.FAILED),
                ResendPlan.Row(1, 100L, DispatchStatus.SENT_UNCONFIRMED),
                ResendPlan.Row(2, 200L, DispatchStatus.DEFERRED)
            )
        )
        assertEquals(listOf(1L, 2L, 3L), ordered.map { it.id })
    }

    @Test
    fun aDeliveredMessageIsNeverInTheResendList() {
        val ordered = ResendPlan.order(
            listOf(
                ResendPlan.Row(1, 100L, DispatchStatus.DELIVERED),
                ResendPlan.Row(2, 200L, DispatchStatus.SENT),
                ResendPlan.Row(3, 300L, DispatchStatus.FAILED)
            )
        )
        assertEquals(listOf(3L), ordered.map { it.id })
    }

    @Test
    fun twoMessagesInTheSameMillisecondKeepTheirInsertionOrder() {
        val ordered = ResendPlan.order(
            listOf(
                ResendPlan.Row(7, 500L, DispatchStatus.FAILED),
                ResendPlan.Row(5, 500L, DispatchStatus.FAILED)
            )
        )
        assertEquals(listOf(5L, 7L), ordered.map { it.id })
    }

    @Test
    fun codeZeroIsExplainedAndIsNotAFinalFailure() {
        val text = SmsFailureNotifier.mapCarrierErrorArabic(0)
        assertTrue(text.contains("0"))
        assertTrue(text.contains("هتتعاد المحاولة"))
        assertFalse(text.contains("{{}"))
        assertFalse(text.contains("%"))
    }
}
