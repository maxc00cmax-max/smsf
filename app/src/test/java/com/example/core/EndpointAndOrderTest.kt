package com.example.core

import com.example.data.DispatchStatus
import com.example.data.channel.TelegramEndpoint
import com.example.sms.ResendPlan
import com.example.sms.SmsFailureNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Bot API host can be reached more than one way, and undelivered messages go out in order. */
class EndpointAndOrderTest {

    @Test
    fun withNoRelayTheDirectHostIsTheOnlyWay() {
        assertEquals(listOf(TelegramEndpoint.DIRECT), TelegramEndpoint.baseUrls(null))
        assertEquals(listOf(TelegramEndpoint.DIRECT), TelegramEndpoint.baseUrls("   "))
    }

    @Test
    fun aSavedRelayIsTriedFirstAndTheDirectHostStaysAsTheFallback() {
        assertEquals(
            listOf("https://relay.example.com", TelegramEndpoint.DIRECT),
            TelegramEndpoint.baseUrls("https://relay.example.com/")
        )
    }

    @Test
    fun aRelayThatIsNotHttpsIsRefused() {
        assertNull(TelegramEndpoint.normalizeRelay("http://relay.example.com"))
        assertNull(TelegramEndpoint.normalizeRelay("relay.example.com"))
        assertNull(TelegramEndpoint.normalizeRelay("https://"))
        assertEquals("https://relay.example.com", TelegramEndpoint.normalizeRelay(" https://relay.example.com/ "))
    }

    @Test
    fun theUrlsKeepTheBotApiShape() {
        assertEquals(
            "https://api.telegram.org/bot123:abc/sendMessage",
            TelegramEndpoint.sendUrl(TelegramEndpoint.DIRECT, "123:abc")
        )
        assertEquals(
            "https://relay.example.com/bot123:abc/getMe",
            TelegramEndpoint.probeUrl("https://relay.example.com", "123:abc")
        )
    }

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
