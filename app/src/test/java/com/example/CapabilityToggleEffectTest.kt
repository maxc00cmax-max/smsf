package com.example

import com.example.data.ChannelSelection
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.SaveOrigin
import com.example.data.SectionMatchMode
import com.example.data.SettingsFreezePolicy
import com.example.sms.InboundDecision
import com.example.sms.InboundGate
import com.example.sms.InboundOutcome
import com.example.sms.ServiceRunPolicy
import com.example.sms.SmsDispatcher
import com.example.sms.TelegramDestinationDispatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The four capability switches, tested on the thing they are supposed to change.
 *
 * Her report was "the toggle does not work at all", and the cause was not the switch widget: the
 * offline edition freezes her configuration once the token is accepted, and every switch was saved
 * as a configuration change, so every tap was refused and the card snapped back. A switch is an
 * on/off control, not a setting, and each one has to reach the runtime path it claims to control.
 */
class CapabilityToggleEffectTest {

    private fun telegramBot() = DispatchDestination(
        id = "b1",
        kind = DestinationKind.TELEGRAM,
        label = "بوت",
        botToken = "123456:ABC",
        chatId = "98765",
        enabled = true
    )

    private fun config(
        forwarding: Boolean = true,
        sms: Boolean = true,
        notifications: Boolean = true,
        selection: ChannelSelection = ChannelSelection.BOTH
    ) = ForwardingConfig(
        isForwardingEnabled = forwarding,
        smsForwardingEnabled = sms,
        matchMode = SectionMatchMode.ALL_SMS,
        smsRuleVerified = true,
        notificationForwardingEnabled = notifications,
        notificationPackages = setOf("com.bank.app"),
        notificationRuleVerified = true,
        channelSelection = selection,
        hasDestinationStore = true,
        destinations = listOf(telegramBot())
    )

    // ---------------------------------------------------------------- the freeze must not eat the switches

    @Test
    fun aFrozenPhoneStillAcceptsTheOnOffSwitchesButNotConfiguration() {
        assertTrue(
            "her own configuration stays frozen",
            SettingsFreezePolicy.refuses(SaveOrigin.USER, frozen = true)
        )
        assertFalse(
            "an on/off control must work on a frozen phone, or the app cannot be stopped",
            SettingsFreezePolicy.refuses(SaveOrigin.CONTROL, frozen = true)
        )
        assertFalse(
            "the app's own safety write is never refused",
            SettingsFreezePolicy.refuses(SaveOrigin.INTERNAL, frozen = true)
        )
        assertFalse(SettingsFreezePolicy.refuses(SaveOrigin.USER, frozen = false))
    }

    @Test
    fun theSettingsLockStillReportsFrozenWhenEitherRuleIsOn() {
        assertTrue(SettingsFreezePolicy.frozen(offlineFrozen = true, gatedLatched = false))
        assertTrue(SettingsFreezePolicy.frozen(offlineFrozen = false, gatedLatched = true))
        assertFalse(SettingsFreezePolicy.frozen(offlineFrozen = false, gatedLatched = false))
    }

    // ---------------------------------------------------------------- SMS source off

    @Test
    fun switchingTheSmsSourceOffStopsCaptureAndForwardingBeforeAnythingIsRead() {
        val decision = InboundGate.evaluate(
            forwardingEnabled = true,
            smsForwardingEnabled = false,
            licenseActive = true,
            criticalThreat = false,
            ruleVerified = true,
            destinationReady = true
        )
        assertEquals(InboundOutcome.IGNORE, decision.outcome)
        assertEquals(InboundDecision.Ignored, decision)
    }

    // ---------------------------------------------------------------- queue pause

    @Test
    fun switchingForwardingOffPausesTheDrainAndLeavesTheRowsQueued() {
        assertTrue(SmsDispatcher.mayDrain(config(forwarding = true)))
        assertFalse(
            "the master switch is the queue's pause button",
            SmsDispatcher.mayDrain(config(forwarding = false))
        )
    }

    // ---------------------------------------------------------------- service and alarm lifecycle

    @Test
    fun theServiceRunsOnlyWhileForwardingAndAtLeastOneSourceAreOn() {
        assertTrue(ServiceRunPolicy.shouldRun(config()))
        assertTrue(ServiceRunPolicy.shouldRun(config(sms = false)))
        assertTrue(ServiceRunPolicy.shouldRun(config(notifications = false)))
        assertFalse(
            "both sources off leaves nothing for the service to do",
            ServiceRunPolicy.shouldRun(config(sms = false, notifications = false))
        )
        assertFalse(
            "forwarding off means no service and no keep-alive alarm",
            ServiceRunPolicy.shouldRun(config(forwarding = false))
        )
    }

    // ---------------------------------------------------------------- telegram channel off

    @Test
    fun switchingTheTelegramChannelOffLeavesNoTelegramDestinationToSendTo() {
        val telegramOff = config(selection = ChannelSelection.SMS_ONLY)
        assertTrue(telegramOff.enabledDestinations().none { it.kind == DestinationKind.TELEGRAM })

        // The queue row for that bot is refused once, with a reason, instead of being retried for ever.
        val row = com.example.data.SmsDispatchEntity(
            id = 1,
            originalSender = "بنك",
            matchedSection = "البنك",
            messageBody = "تم إيداع",
            targetPhone = "",
            subscriptionId = -1,
            dedupeHash = "h",
            destinationId = "b1",
            destinationLabel = "بوت",
            channel = com.example.data.channel.DispatchChannelNames.TELEGRAM
        )
        kotlinx.coroutines.runBlocking {
            val result = TelegramDestinationDispatch.send(row, telegramOff) {
                error("the transport must not be reached while the channel is off")
            }
            assertTrue(result is com.example.data.channel.ChannelSendResult.Rejected)
            assertEquals(
                "destination_unavailable",
                (result as com.example.data.channel.ChannelSendResult.Rejected).reason
            )
        }
    }

    @Test
    fun switchingTheTelegramChannelBackOnRestoresItsDestination() {
        val telegramOn = config(selection = ChannelSelection.TELEGRAM_ONLY)
        assertTrue(telegramOn.enabledDestinations().any { it.kind == DestinationKind.TELEGRAM })
    }

    // ---------------------------------------------------------------- notification source off

    @Test
    fun switchingTheNotificationSourceOffIsVisibleToTheListenerWithoutKillingIt() {
        val notificationsOff = config(notifications = false)
        // The listener reads this snapshot on every notification; the source switch rewrites it in the
        // same save, so the change takes effect on the next notification rather than at next restart.
        assertFalse(notificationsOff.isNotificationSourceReady)
        assertTrue(
            "the SMS source keeps the pipeline alive",
            notificationsOff.isSmsSourceReady
        )
        assertTrue(ServiceRunPolicy.shouldRun(notificationsOff))
    }
}
