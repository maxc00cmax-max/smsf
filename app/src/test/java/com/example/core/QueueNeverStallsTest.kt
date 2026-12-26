package com.example.core

import com.example.data.DispatchDestination
import com.example.data.DestinationKind
import com.example.data.ForwardingConfig
import com.example.data.SectionMatchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The queue stalled for two hours on a verdict, not on an attempt, and the only destination she had
 * could not match anything. Both are named here.
 */
class QueueNeverStallsTest {

    private fun destination(
        acceptSms: Boolean = true,
        acceptNotifications: Boolean = false,
        packages: Set<String> = emptySet(),
        pattern: String = "",
        sectionFilter: String = "",
        modeAll: Boolean = false,
        subId: Int = -2,
        chatId: String = "42",
        enabled: Boolean = true
    ) = DispatchDestination(
        id = "d1",
        kind = DestinationKind.TELEGRAM,
        label = "روكت",
        enabled = enabled,
        botToken = "t",
        chatId = chatId,
        acceptSms = acceptSms,
        acceptNotifications = acceptNotifications,
        notificationPackageFilter = packages,
        notificationPatternFilter = pattern,
        smsSectionFilter = sectionFilter,
        smsMatchMode = if (modeAll) SectionMatchMode.ALL_SMS else null,
        smsReceiveSubId = subId
    )

    @Test
    fun bothSwitchesOffIsNamedNotSilent() {
        val verdict = DestinationHealth.of(destination(acceptSms = false, acceptNotifications = false), emptySet())
        assertNotNull(verdict)
        assertEquals("both_sources_off", verdict!!.code)
        assertTrue(verdict.arabic.contains("مقفول على المصدرين"))
    }

    @Test
    fun aDisabledDestinationIsNotAWarning() {
        assertNull(DestinationHealth.of(destination(enabled = false, acceptSms = false), emptySet()))
    }

    @Test
    fun notificationsOnWithNoAppsAndNoGlobalRuleIsNamed() {
        val verdict = DestinationHealth.of(destination(acceptSms = false, acceptNotifications = true), emptySet())
        assertEquals("notif_filter_impossible", verdict?.code)
    }

    @Test
    fun anEmptyPerBotFilterThatInheritsAGlobalRuleIsNotAWarning() {
        val config = ForwardingConfig(notificationPackages = setOf("com.bank.app"))
        val verdict = DestinationHealth.of(
            destination(acceptSms = false, acceptNotifications = true),
            emptySet(),
            config
        )
        assertNull("a blank filter inherits the global selection", verdict)
    }

    @Test
    fun aBlankSmsFilterThatInheritsAGlobalSectionIsNotAWarning() {
        val config = ForwardingConfig(sectionName = "ROKET")
        assertNull(DestinationHealth.of(destination(acceptSms = true), emptySet(), config))
    }

    @Test
    fun anSmsFilterThatCanNeverMatchIsNamed() {
        val verdict = DestinationHealth.of(destination(acceptSms = true), emptySet(), ForwardingConfig())
        assertEquals("sms_filter_blank", verdict?.code)
    }

    @Test
    fun aSimThatIsNotInThePhoneIsNamed() {
        val verdict = DestinationHealth.of(
            destination(acceptSms = true, sectionFilter = "ROKET", subId = 3),
            availableSubIds = setOf(1, 2),
            config = ForwardingConfig()
        )
        assertEquals("sim_missing", verdict?.code)
    }

    @Test
    fun aMissingChatIsNamed() {
        val verdict = DestinationHealth.of(destination(chatId = ""), emptySet(), ForwardingConfig())
        assertEquals("chat_missing", verdict?.code)
    }

    @Test
    fun aHealthyDestinationSaysNothing() {
        val verdict = DestinationHealth.of(
            destination(acceptSms = true, sectionFilter = "ROKET", subId = 1),
            availableSubIds = setOf(1),
            config = ForwardingConfig()
        )
        assertNull(verdict)
    }

    @Test
    fun theHealthLineNamesTheBotAndTheReason() {
        val line = DestinationHealth.firstWarning(
            listOf(destination(acceptSms = false, acceptNotifications = false)),
            emptySet(),
            ForwardingConfig()
        )
        assertTrue(line!!.contains("روكت"))
        assertTrue(line.contains("مقفول على المصدرين"))
    }

    @Test
    fun theNetworkReadingTreatsAVpnAsAPathNotAnOutage() {
        // The rule the old gate broke: a VPN on top of a working network is connected, and the words
        // say so instead of claiming there is no internet.
        val vpn = NetworkTruth.Reading(connected = true, vpnActive = true, validated = true)
        assertEquals("VPN شغال والاتصال متاح", vpn.arabic)
        val offline = NetworkTruth.Reading(connected = false, vpnActive = false, validated = false)
        assertEquals("مفيش اتصال بالإنترنت", offline.arabic)
    }
}
