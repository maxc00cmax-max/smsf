package com.example

import com.example.data.ChannelSelection
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.NotificationRuleDraft
import com.example.data.SectionMatchMode
import com.example.sms.AppReadinessEvaluator
import com.example.sms.AppReadinessInput
import com.example.sms.ConfigRepairEngine
import com.example.sms.EvidenceSnapshot
import com.example.sms.PermissionsSnapshot
import com.example.sms.ProofState
import com.example.sms.RepairAction
import com.example.sms.SetupStepId
import com.example.sms.UnifiedPrimaryAction
import com.example.sms.UnifiedStatusPresenter
import com.example.sms.UnifiedTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedStatusAndRepairTest {

    private fun grantedPerms() = PermissionsSnapshot(
        readSms = true,
        receiveSms = true,
        sendSms = true,
        readPhoneState = true,
        postNotifications = true,
        notificationAccessGranted = true,
        batteryOptimizationIgnored = true,
        autoRevokeWhitelisted = true,
        backgroundUnrestricted = true,
        backgroundDataAllowed = true,
        exactAlarmAllowed = true,
        fullScreenIntentAllowed = true,
        accessibilityCaptureGranted = true
    )

    private fun telegramBot(
        id: String = "b1",
        label: String = "بوت المتجر",
        token: String = "123456:ABC",
        chatId: String = "1001",
        acceptSms: Boolean = true,
        acceptNotifications: Boolean = true,
        pkgs: Set<String> = emptySet(),
        pattern: String = ""
    ) = DispatchDestination(
        id = id,
        kind = DestinationKind.TELEGRAM,
        label = label,
        botToken = token,
        chatId = chatId,
        enabled = true,
        acceptSms = acceptSms,
        acceptNotifications = acceptNotifications,
        notificationPackageFilter = pkgs,
        notificationPatternFilter = pattern
    )

    @Test
    fun `extractPlainKeyword strips regex syntax safely`() {
        assertEquals("تحويل فودافون", ConfigRepairEngine.extractPlainKeyword("regex:^(تحويل|فودافون)+\\d*$"))
    }

    @Test
    fun `global all apps with only scoped bots offers add general bot or convert`() {
        val scoped = telegramBot(id = "scoped", label = "بوت البنك", pkgs = setOf("com.bank.app"))
        val draft = NotificationRuleDraft(
            enabled = true,
            selectedPackages = emptySet(),
            captureAll = true,
            captureOngoing = true,
            mode = NotificationFormatMode.ALL_FROM_APP,
            pattern = "",
            sampleTitle = "",
            sampleBody = ""
        )
        val proposal = ConfigRepairEngine.evaluateGlobalNotificationSave(
            draft = draft,
            config = ForwardingConfig(destinations = listOf(scoped)),
            destinations = listOf(scoped)
        )
        assertNotNull(proposal)
        assertEquals("global_all_needs_general_bot", proposal?.id)
        assertTrue(proposal?.primaryAction is RepairAction.OpenAddGeneralBotPrompt)
        assertTrue(proposal?.secondaryAction is RepairAction.ConvertBotToGeneral)
    }

    @Test
    fun `invalid global regex proposes keyword conversion`() {
        val draft = NotificationRuleDraft(
            enabled = true,
            selectedPackages = setOf("com.bank.app"),
            captureAll = false,
            captureOngoing = true,
            mode = NotificationFormatMode.REGEX_PATTERN,
            pattern = "[unclosed(bank",
            sampleTitle = "",
            sampleBody = ""
        )
        val proposal = ConfigRepairEngine.evaluateGlobalNotificationSave(
            draft = draft,
            config = ForwardingConfig(),
            destinations = listOf(telegramBot())
        )
        assertEquals("notif_regex_invalid", proposal?.id)
        assertTrue(proposal?.primaryAction is RepairAction.SwitchNotificationRegexToKeyword)
    }

    @Test
    fun `specific apps empty offers app picker or switch to all apps`() {
        val draft = NotificationRuleDraft(
            enabled = true,
            selectedPackages = emptySet(),
            captureAll = false,
            captureOngoing = true,
            mode = NotificationFormatMode.ALL_FROM_APP,
            pattern = "",
            sampleTitle = "",
            sampleBody = ""
        )
        val proposal = ConfigRepairEngine.evaluateGlobalNotificationSave(
            draft = draft,
            config = ForwardingConfig(),
            destinations = listOf(telegramBot())
        )
        assertEquals("notif_no_apps_selected", proposal?.id)
        assertEquals(RepairAction.SwitchNotificationToAllApps, proposal?.secondaryAction)
    }

    @Test
    fun `disjoint global apps without general bot offers add bot or merge`() {
        val scoped = telegramBot(pkgs = setOf("com.bank.a"))
        val draft = NotificationRuleDraft(
            enabled = true,
            selectedPackages = setOf("com.wallet.b"),
            captureAll = false,
            captureOngoing = true,
            mode = NotificationFormatMode.ALL_FROM_APP,
            pattern = "",
            sampleTitle = "",
            sampleBody = ""
        )
        val proposal = ConfigRepairEngine.evaluateGlobalNotificationSave(
            draft = draft,
            config = ForwardingConfig(destinations = listOf(scoped)),
            destinations = listOf(scoped)
        )
        assertEquals("notif_disjoint_no_general_bot", proposal?.id)
        val merge = proposal?.secondaryAction as? RepairAction.MergeGlobalWithScopedPackages
        assertEquals(setOf("com.bank.a", "com.wallet.b"), merge?.mergedPackages)
    }

    @Test
    fun `bot save detects no sources, duplicate, invalid regex, and last general bot`() {
        val cfg = ForwardingConfig(
            isForwardingEnabled = true,
            notificationForwardingEnabled = true,
            notificationCaptureAll = true
        )
        val noSource = telegramBot(acceptSms = false, acceptNotifications = false)
        assertEquals(
            "bot_no_sources",
            ConfigRepairEngine.evaluateBotSave(noSource, emptyList(), cfg, grantedPerms())?.id
        )

        val existing = telegramBot(id = "old", token = "99:XYZ", chatId = "555")
        val dup = telegramBot(id = "new", token = "99:XYZ", chatId = "555")
        assertEquals(
            "bot_duplicate_credentials",
            ConfigRepairEngine.evaluateBotSave(dup, listOf(existing), cfg, grantedPerms())?.id
        )

        val badRegex = telegramBot(id = "rx", pattern = "regex:[broken")
        assertEquals(
            "bot_regex_invalid",
            ConfigRepairEngine.evaluateBotSave(badRegex, emptyList(), cfg, grantedPerms())?.id
        )

        val scopingLastGeneral = existing.copy(notificationPackageFilter = setOf("com.app.one"))
        assertEquals(
            "bot_edit_leaves_global_uncovered",
            ConfigRepairEngine.evaluateBotSave(scopingLastGeneral, listOf(existing), cfg, grantedPerms())?.id
        )
    }

    @Test
    fun `bot delete protects last destination and last general bot`() {
        val onlyBot = telegramBot(id = "only")
        val cfg = ForwardingConfig(
            isForwardingEnabled = true,
            notificationForwardingEnabled = true,
            notificationCaptureAll = true,
            destinations = listOf(onlyBot)
        )
        assertEquals(
            "delete_last_destination",
            ConfigRepairEngine.evaluateBotDelete(onlyBot, listOf(onlyBot), cfg)?.id
        )

        val scoped = telegramBot(id = "scoped", pkgs = setOf("com.app.a"))
        val general = telegramBot(id = "general", token = "22:BBB", chatId = "2002")
        val cfg2 = cfg.copy(destinations = listOf(scoped, general))
        assertEquals(
            "delete_last_general_bot",
            ConfigRepairEngine.evaluateBotDelete(general, listOf(scoped, general), cfg2)?.id
        )
    }

    @Test
    fun `sms rule save and channel selection produce instant fixes`() {
        assertEquals(
            "sms_blank_section",
            ConfigRepairEngine.evaluateSmsRuleSave(
                smsEnabled = true,
                sectionName = "",
                mode = SectionMatchMode.SENDER_ONLY,
                destinations = listOf(telegramBot()),
                permissions = grantedPerms()
            )?.id
        )
        assertEquals(
            "sms_no_bot_accepts",
            ConfigRepairEngine.evaluateSmsRuleSave(
                smsEnabled = true,
                sectionName = "",
                mode = SectionMatchMode.ALL_SMS,
                destinations = listOf(telegramBot(acceptSms = false)),
                permissions = grantedPerms()
            )?.id
        )
        assertEquals(
            "channel_sms_no_permission",
            ConfigRepairEngine.evaluateChannelSelection(
                selection = ChannelSelection.SMS_ONLY,
                permissions = grantedPerms().copy(sendSms = false),
                destinations = emptyList()
            )?.id
        )
        assertNull(
            ConfigRepairEngine.evaluateChannelSelection(
                selection = ChannelSelection.TELEGRAM_ONLY,
                permissions = grantedPerms(),
                destinations = listOf(telegramBot())
            )
        )
    }

    @Test
    fun `unified status never shows green headline when listener is disconnected even with historical proof`() {
        val now = 10_000_000L
        val cfg = ForwardingConfig(
            isForwardingEnabled = true,
            smsForwardingEnabled = false,
            notificationForwardingEnabled = true,
            notificationCaptureAll = true,
            notificationRuleVerified = true,
            channelSelection = ChannelSelection.TELEGRAM_ONLY,
            destinations = listOf(telegramBot())
        )
        val evidence = EvidenceSnapshot(
            captureQueuedAtMs = now - 60_000L,
            captureLabel = "Vodafone",
            sendSuccessAtMs = now - 30_000L,
            sendSuccessTarget = "بوت المتجر"
        )
        val readiness = AppReadinessEvaluator.evaluate(
            AppReadinessInput(
                config = cfg,
                permissions = grantedPerms(),
                listenerConnected = false,
                serviceRunning = true,
                internetAvailable = true,
                licenseActive = true,
                offlineEdition = true,
                offlineExpiresAtMs = now + 86_400_000L,
                securityAudit = null,
                queuedCount = 0,
                droppedCount = 0,
                lastDispatchError = null,
                nowMs = now,
                evidence = evidence
            )
        )
        val unified = UnifiedStatusPresenter.present(
            config = cfg,
            permissions = grantedPerms(),
            listenerConnected = false,
            serviceRunning = true,
            licenseActive = true,
            readiness = readiness
        )

        assertEquals(UnifiedTone.CRITICAL, unified.tone)
        assertEquals(UnifiedPrimaryAction.RunAutoRecover, unified.primaryAction)
        assertTrue(unified.proofLineArabic.contains("آخر التقاط"))
        assertTrue(unified.proofLineArabic.contains("آخر إرسال"))
        assertFalse(unified.isSetupComplete)
        assertEquals(SetupStepId.PERMISSIONS, unified.setupSteps.first { it.isCurrent }.id)
    }

    @Test
    fun `unified status is HEALTHY_PROVEN and setup complete when all checks pass and delivery is proven`() {
        val now = 10_000_000L
        val cfg = ForwardingConfig(
            isForwardingEnabled = true,
            smsForwardingEnabled = false,
            notificationForwardingEnabled = true,
            notificationCaptureAll = true,
            notificationFormatMode = NotificationFormatMode.ALL_FROM_APP,
            notificationRuleVerified = true,
            channelSelection = ChannelSelection.TELEGRAM_ONLY,
            destinations = listOf(telegramBot())
        )
        val evidence = EvidenceSnapshot(
            captureQueuedAtMs = now - 60_000L,
            captureLabel = "Vodafone",
            sendSuccessAtMs = now - 30_000L,
            sendSuccessTarget = "بوت المتجر"
        )
        val readiness = AppReadinessEvaluator.evaluate(
            AppReadinessInput(
                config = cfg,
                permissions = grantedPerms(),
                listenerConnected = true,
                serviceRunning = true,
                internetAvailable = true,
                licenseActive = true,
                offlineEdition = true,
                offlineExpiresAtMs = now + 30L * 86_400_000L,
                securityAudit = null,
                queuedCount = 0,
                droppedCount = 0,
                lastDispatchError = null,
                nowMs = now,
                evidence = evidence
            )
        )
        assertEquals(ProofState.PROVEN, readiness.deliveryProof.state)
        val unified = UnifiedStatusPresenter.present(
            config = cfg,
            permissions = grantedPerms(),
            listenerConnected = true,
            serviceRunning = true,
            licenseActive = true,
            readiness = readiness,
            selfTestPassed = true
        )
        assertEquals(UnifiedTone.HEALTHY_PROVEN, unified.tone)
        assertTrue(unified.isSetupComplete)
        assertEquals(4, unified.completedStepsCount)
        assertEquals(UnifiedPrimaryAction.RunSelfTest, unified.primaryAction)
    }
}
