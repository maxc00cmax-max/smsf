package com.example

import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.NotificationRuleDraft
import com.example.sms.NotificationScopeCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationScopeCoordinatorTest {

    private fun scopedBot(
        token: String = "111:aaa",
        chatId: String = "1001",
        label: String = "بوت البنك",
        packages: Set<String> = setOf("com.bank.app"),
        enabled: Boolean = true
    ) = DispatchDestination.telegram(
        botToken = token,
        chatId = chatId,
        label = label
    ).copy(
        enabled = enabled,
        acceptSms = false,
        acceptNotifications = true,
        notificationPackageFilter = packages
    )

    private fun generalBot(
        token: String = "222:bbb",
        chatId: String = "2002",
        label: String = "البوت العام",
        enabled: Boolean = true
    ) = DispatchDestination.telegram(
        botToken = token,
        chatId = chatId,
        label = label
    ).copy(
        enabled = enabled,
        acceptSms = true,
        acceptNotifications = true,
        notificationPackageFilter = emptySet()
    )

    private fun allAppsDraft(enabled: Boolean = true, captureAll: Boolean = true, pkgs: Set<String> = emptySet()) =
        NotificationRuleDraft(
            enabled = enabled,
            selectedPackages = pkgs,
            captureAll = captureAll,
            captureOngoing = true,
            mode = NotificationFormatMode.ALL_FROM_APP,
            pattern = "",
            sampleTitle = "",
            sampleBody = ""
        )

    @Test
    fun `blocks global captureAll when only app-specific notification bots exist`() {
        val decision = NotificationScopeCoordinator.evaluateGlobalSave(
            draft = allAppsDraft(),
            destinations = listOf(scopedBot(packages = setOf("com.bank.app", "com.whatsapp")))
        )
        assertTrue(decision is NotificationScopeCoordinator.GlobalSaveDecision.BlockedNeedsGeneralBot)
        val blocked = decision as NotificationScopeCoordinator.GlobalSaveDecision.BlockedNeedsGeneralBot
        assertEquals(2, blocked.scopedAppsCount)
        assertTrue(blocked.reasonArabic.contains("بوت البنك"))
    }

    @Test
    fun `allows global captureAll when both scoped and general bots exist`() {
        val decision = NotificationScopeCoordinator.evaluateGlobalSave(
            draft = allAppsDraft(),
            destinations = listOf(scopedBot(), generalBot())
        )
        assertTrue(decision is NotificationScopeCoordinator.GlobalSaveDecision.AllowedCoordinated)
        val ok = decision as NotificationScopeCoordinator.GlobalSaveDecision.AllowedCoordinated
        assertEquals(1, ok.scopedBots.size)
        assertEquals(1, ok.generalBots.size)
    }

    @Test
    fun `allows global captureAll when no scoped bots exist or notifications turned off`() {
        assertEquals(
            NotificationScopeCoordinator.GlobalSaveDecision.Allowed,
            NotificationScopeCoordinator.evaluateGlobalSave(allAppsDraft(), listOf(generalBot()))
        )
        assertEquals(
            NotificationScopeCoordinator.GlobalSaveDecision.Allowed,
            NotificationScopeCoordinator.evaluateGlobalSave(allAppsDraft(enabled = false), listOf(scopedBot()))
        )
        assertEquals(
            NotificationScopeCoordinator.GlobalSaveDecision.Allowed,
            NotificationScopeCoordinator.evaluateGlobalSave(allAppsDraft(), listOf(scopedBot(enabled = false)))
        )
    }

    @Test
    fun `warns when global selected packages are disjoint from scoped bot packages`() {
        val decision = NotificationScopeCoordinator.evaluateGlobalSave(
            draft = allAppsDraft(captureAll = false, pkgs = setOf("com.other.app")),
            destinations = listOf(scopedBot(packages = setOf("com.bank.app")))
        )
        assertTrue(decision is NotificationScopeCoordinator.GlobalSaveDecision.WarningDisjointPackages)
    }

    @Test
    fun `validateBotRouting rejects empty source bots and invalid regex`() {
        val noSource = generalBot().copy(acceptSms = false, acceptNotifications = false)
        assertNotNull(NotificationScopeCoordinator.validateBotRouting(noSource))

        val badRegex = generalBot().copy(notificationPatternFilter = "regex:[unclosed")
        assertNotNull(NotificationScopeCoordinator.validateBotRouting(badRegex))

        val validRegex = generalBot().copy(notificationPatternFilter = "regex:تحويل\\s+\\d+")
        assertNull(NotificationScopeCoordinator.validateBotRouting(validRegex))

        val validKeyword = scopedBot().copy(notificationPatternFilter = "إيداع")
        assertNull(NotificationScopeCoordinator.validateBotRouting(validKeyword))
    }

    @Test
    fun `willLeaveGlobalAllWithoutGeneralBot detects scoping the last general bot`() {
        val existingGeneral = generalBot()
        val cfg = ForwardingConfig(
            notificationForwardingEnabled = true,
            notificationCaptureAll = true,
            destinations = listOf(existingGeneral)
        )
        val scopedUpdate = existingGeneral.copy(notificationPackageFilter = setOf("com.bank.app"))
        assertTrue(
            NotificationScopeCoordinator.willLeaveGlobalAllWithoutGeneralBot(
                updated = scopedUpdate,
                allDestinations = listOf(existingGeneral),
                config = cfg
            )
        )

        val cfgWithSecondGeneral = cfg.copy(
            destinations = listOf(existingGeneral, generalBot(token = "333:ccc", chatId = "3003"))
        )
        assertFalse(
            NotificationScopeCoordinator.willLeaveGlobalAllWithoutGeneralBot(
                updated = scopedUpdate,
                allDestinations = cfgWithSecondGeneral.destinations,
                config = cfgWithSecondGeneral
            )
        )
    }

    @Test
    fun `matchesExistingScopedBot detects duplicate token and chatId`() {
        val existing = listOf(scopedBot(token = "111:aaa", chatId = "1001"))
        assertTrue(NotificationScopeCoordinator.matchesExistingScopedBot("111:aaa", "1001", existing))
        assertFalse(NotificationScopeCoordinator.matchesExistingScopedBot("999:zzz", "1001", existing))
        assertFalse(NotificationScopeCoordinator.matchesExistingScopedBot("111:aaa", "9999", existing))
    }
}
