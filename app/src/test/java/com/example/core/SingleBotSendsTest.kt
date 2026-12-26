package com.example.core

import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.sms.TelegramDestinationDispatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The regression she hit: every message stopped in the queue on a destination that has exactly one bot.
 * A single-bot destination must attempt a send on the first pass, every time.
 */
class SingleBotSendsTest {

    private fun destination() = DispatchDestination(
        id = "d1",
        kind = DestinationKind.TELEGRAM,
        label = "روكت",
        enabled = true,
        botToken = "123:abc",
        chatId = "42"
    )

    private fun row() = SmsDispatchEntity(
        id = 1L,
        originalSender = "VF-Cash",
        matchedSection = "VF-Cash",
        messageBody = "نص",
        targetPhone = "",
        subscriptionId = 1,
        dedupeHash = "h1",
        destinationId = "d1",
        channel = "TELEGRAM",
        createdAtMs = 1_000L
    )

    @Test
    fun oneBotAndOneQueuedRowAttemptsASendOnTheFirstPass() = runBlocking {
        var attempts = 0
        val config = ForwardingConfig(
            destinations = listOf(destination()),
            channelSelection = com.example.data.ChannelSelection.TELEGRAM_ONLY
        )
        val result = TelegramDestinationDispatch.send(row(), config) { credentials ->
            attempts++
            assertEquals("123:abc", credentials.botToken)
            assertEquals("42", credentials.chatId)
            ChannelSendResult.Accepted
        }
        assertEquals("the row must be attempted, not held", 1, attempts)
        assertTrue(result is ChannelSendResult.Accepted)
    }

    @Test
    fun aSingleBotWithAFreshStateIsAlwaysChosen() {
        val pool = listOf(com.example.data.channel.BotPoolPolicy.Bot("d1", "123:abc", "42"))
        val chosen = com.example.data.channel.BotPoolPolicy.choose(pool, mutableMapOf(), 5_000L)
        assertEquals("d1", chosen?.id)
    }
}

/** The state that made ten rows queue in silence must never be silent again. */
class ForwardingOffIsLoudTest {

    private fun input(forwardingEnabled: Boolean) = com.example.sms.HealthStateWatch.Input(
        forwardingEnabled = forwardingEnabled,
        heldCount = 10,
        heldReason = "",
        internetAvailable = true,
        serviceRunning = true,
        listenerConnected = true,
        notificationSourceEnabled = true,
        missingPermissionArabic = "",
        lastDeliveryFailureArabic = ""
    )

    @Test
    fun forwardingOffIsAStateNotSilence() {
        val state = com.example.sms.HealthStateWatch.evaluate(input(forwardingEnabled = false))
        assertTrue(state.signals.contains(com.example.sms.HealthStateWatch.Signal.FORWARDING_OFF))
        assertTrue(state.reasons.values.first().contains("مش هتتبعت"))
    }

    @Test
    fun forwardingOnWithHeldMessagesStillReportsThem() {
        val state = com.example.sms.HealthStateWatch.evaluate(input(forwardingEnabled = true))
        assertTrue(state.signals.contains(com.example.sms.HealthStateWatch.Signal.DELIVERY_HELD))
        assertTrue(!state.signals.contains(com.example.sms.HealthStateWatch.Signal.FORWARDING_OFF))
    }
}
