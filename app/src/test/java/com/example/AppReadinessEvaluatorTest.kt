package com.example

import com.example.data.ChannelSelection
import com.example.data.DestinationKind
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.security.SecurityAuditReport
import com.example.sms.AppHealthReporter
import com.example.sms.AppReadinessEvaluator
import com.example.sms.AppReadinessInput
import com.example.sms.CaptureDecision
import com.example.sms.CaptureOutcome
import com.example.sms.EvidenceSnapshot
import com.example.sms.PermissionsSnapshot
import com.example.sms.ReadinessFixTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppReadinessEvaluatorTest {

    private fun allPermissions() = PermissionsSnapshot(
        readSms = true,
        receiveSms = true,
        sendSms = true,
        readPhoneState = true,
        postNotifications = true,
        notificationAccessGranted = true,
        batteryOptimizationIgnored = true,
        autoRevokeWhitelisted = true,
        backgroundUnrestricted = true,
        backgroundDataAllowed = true
    )

    private fun telegramBot(id: String = "b1") = DispatchDestination(
        id = id,
        kind = DestinationKind.TELEGRAM,
        label = "بوت",
        botToken = "123456:ABC",
        chatId = "98765",
        enabled = true
    )

    private fun healthyConfig() = ForwardingConfig(
        isForwardingEnabled = true,
        smsForwardingEnabled = true,
        matchMode = com.example.data.SectionMatchMode.ALL_SMS,
        smsRuleVerified = true,
        notificationForwardingEnabled = true,
        notificationPackages = setOf("com.bank.app"),
        notificationRuleVerified = true,
        channelSelection = ChannelSelection.TELEGRAM_ONLY,
        destinations = listOf(telegramBot())
    )

    private fun healthyInput(
        config: ForwardingConfig = healthyConfig(),
        perms: PermissionsSnapshot = allPermissions(),
        listenerConnected: Boolean = true,
        serviceRunning: Boolean = true,
        internetAvailable: Boolean = true,
        licenseActive: Boolean = true,
        offlineEdition: Boolean = false,
        offlineExpiresAtMs: Long = 0L,
        audit: SecurityAuditReport? = null,
        droppedCount: Int = 0,
        lastError: String? = null,
        nowMs: Long = 10_000_000_000L,
        queuedCount: Int = 0,
        evidence: EvidenceSnapshot = provenEvidence(nowMs)
    ) = AppReadinessInput(
        config = config,
        permissions = perms,
        listenerConnected = listenerConnected,
        serviceRunning = serviceRunning,
        internetAvailable = internetAvailable,
        licenseActive = licenseActive,
        offlineEdition = offlineEdition,
        offlineExpiresAtMs = offlineExpiresAtMs,
        securityAudit = audit,
        queuedCount = queuedCount,
        droppedCount = droppedCount,
        lastDispatchError = lastError,
        nowMs = nowMs,
        evidence = evidence
    )

    /**
     * A pipeline that really ran: a notification captured a minute ago and a message Telegram
     * accepted thirty seconds ago. Only this shape may be reported as ready.
     */
    private fun provenEvidence(nowMs: Long) = EvidenceSnapshot(
        listenerConnectedAtMs = nowMs - 600_000L,
        listenerCallbackAtMs = nowMs - 120_000L,
        captureAllowedAtMs = nowMs - 90_000L,
        captureQueuedAtMs = nowMs - 90_000L,
        capturePackage = "com.bank.app",
        captureLabel = "البنك",
        sendAttemptAtMs = nowMs - 30_000L,
        sendSuccessAtMs = nowMs - 30_000L,
        sendSuccessChannel = "TELEGRAM",
        sendSuccessTarget = "بوت",
        drainAtMs = nowMs - 30_000L,
        drainProgressAtMs = nowMs - 30_000L
    )

    @Test
    fun healthyEndToEndReports100PercentAndLockScreenReady() {
        val report = AppReadinessEvaluator.evaluate(healthyInput())
        assertEquals(100, report.readinessPercent)
        assertTrue(report.isReadyEndToEnd)
        assertFalse(report.hasCriticalBlocker)
        assertTrue(report.issues.isEmpty())
    }

    @Test
    fun aPerfectConfigurationWithNoEvidenceIsNeverReportedAsReady() {
        // This is the defect she reported: every setting right, nothing captured, nothing delivered,
        // and the screen still said ready. The report must say unproven instead.
        val report = AppReadinessEvaluator.evaluate(healthyInput(evidence = EvidenceSnapshot()))
        assertFalse(report.isReadyEndToEnd)
        assertFalse(report.isProvenEndToEnd)
        assertTrue(report.readinessPercent < 100)
        assertTrue(report.issues.any { it.id == "capture_unproven" })
        assertTrue(report.issues.any { it.id == "delivery_unproven" })
        assertTrue(report.summaryArabic.contains("لا يوجد دليل"))
        assertEquals(
            ReadinessFixTarget.RUN_SELF_TEST,
            report.issues.first { it.id == "delivery_unproven" }.fixTarget
        )
    }

    @Test
    fun aFailedLastDeliveryIsACriticalBlockerThatPointsAtTheSelfTest() {
        val evidence = provenEvidence(10_000_000_000L).copy(
            sendFailureAtMs = 9_999_990_000L,
            sendFailureCode = "bot_blocked",
            sendFailureArabic = "البوت محظور من المحادثة، أرسل Start للبوت من جديد"
        )
        val report = AppReadinessEvaluator.evaluate(healthyInput(evidence = evidence))
        assertTrue(report.hasCriticalBlocker)
        val issue = report.issues.first { it.id == "delivery_failed" }
        assertEquals(ReadinessFixTarget.RUN_SELF_TEST, issue.fixTarget)
        assertTrue(issue.detailArabic.contains("Start"))
    }

    @Test
    fun aQueueThatNeverMovesIsACriticalBlocker() {
        val evidence = provenEvidence(10_000_000_000L).copy(
            drainProgressAtMs = 0L,
            drainAtMs = 10_000_000_000L
        )
        val report = AppReadinessEvaluator.evaluate(
            healthyInput(queuedCount = 3, evidence = evidence)
        )
        assertTrue(report.hasCriticalBlocker)
        assertTrue(report.issues.any { it.id == "queue_stuck" })
    }

    @Test
    fun allOsPermissionsGrantedButUnverifiedRulesNeverReport100Percent() {
        val cfg = healthyConfig().copy(smsRuleVerified = false, notificationRuleVerified = false)
        val report = AppReadinessEvaluator.evaluate(healthyInput(config = cfg))
        assertTrue(report.readinessPercent < 100)
        assertTrue(report.hasCriticalBlocker)
        assertTrue(report.issues.any { it.id == "sms_rule_unverified" })
        assertTrue(report.issues.any { it.id == "notif_rule_unverified" })
    }

    @Test
    fun notificationAccessGrantedButListenerDisconnectedFlagsRebindFix() {
        val report = AppReadinessEvaluator.evaluate(healthyInput(listenerConnected = false))
        assertTrue(report.hasCriticalBlocker)
        val issue = report.issues.first { it.id == "notif_listener_disconnected" }
        assertEquals(ReadinessFixTarget.REBIND_LISTENER, issue.fixTarget)
    }

    @Test
    fun telegramWithoutInternetIsFlaggedAsCriticalBlocker() {
        val report = AppReadinessEvaluator.evaluate(healthyInput(internetAvailable = false))
        assertTrue(report.hasCriticalBlocker)
        assertTrue(report.issues.any { it.id == "no_internet" })
    }

    @Test
    fun forwardingDisabledIsFlaggedEvenWhenEveryPermissionIsGranted() {
        val report = AppReadinessEvaluator.evaluate(
            healthyInput(config = healthyConfig().copy(isForwardingEnabled = false))
        )
        assertTrue(report.hasCriticalBlocker)
        val issue = report.issues.first { it.id == "forwarding_off" }
        assertEquals(ReadinessFixTarget.ENABLE_FORWARDING, issue.fixTarget)
    }

    @Test
    fun clockTamperIsFlaggedWithDateSettingsFix() {
        val audit = SecurityAuditReport(
            isDebuggerDetected = false,
            isRootDetected = false,
            isHookFrameworkDetected = false,
            isSignatureMismatch = false,
            isClockTampered = true,
            isProxyOrVpnDetected = false,
            isCloneOrVirtualDetected = false,
            isKeystoreBacked = true,
            apkSignatureSha256 = "abc"
        )
        val report = AppReadinessEvaluator.evaluate(healthyInput(audit = audit))
        assertTrue(report.hasCriticalBlocker)
        assertEquals(
            ReadinessFixTarget.OPEN_DATE_SETTINGS,
            report.issues.first { it.id == "clock_tampered" }.fixTarget
        )
    }

    @Test
    fun lockScreenBatteryBackgroundAndDataRestrictionsAreAllSurfaced() {
        val perms = allPermissions().copy(
            batteryOptimizationIgnored = false,
            backgroundUnrestricted = false,
            backgroundDataAllowed = false,
            autoRevokeWhitelisted = false
        )
        val report = AppReadinessEvaluator.evaluate(healthyInput(perms = perms))
        assertFalse(report.isReadyEndToEnd)
        assertTrue(report.issues.any { it.id == "battery_optimized" })
        assertTrue(report.issues.any { it.id == "background_restricted" })
        assertTrue(report.issues.any { it.id == "background_data_blocked" })
        assertTrue(report.issues.any { it.id == "auto_revoke_enabled" })
    }

    @Test
    fun stoppedServiceWhenReadyIsFlaggedWithRestartAction() {
        val report = AppReadinessEvaluator.evaluate(healthyInput(serviceRunning = false))
        val issue = report.issues.first { it.id == "service_stopped" }
        assertEquals(ReadinessFixTarget.REBIND_LISTENER, issue.fixTarget)
    }

    @Test
    fun appHealthReporterFlagsUnverifiedRulesAndMissingInternet() {
        val snap = AppHealthReporter.buildSnapshot(
            AppHealthReporter.HealthInput(
                config = healthyConfig().copy(smsRuleVerified = false, notificationRuleVerified = false),
                permissions = allPermissions(),
                listenerConnected = true,
                queuedCount = 0,
                droppedCount = 0,
                securityAudit = null,
                licenseActive = true,
                offlineEdition = false,
                offlineExpiresAtMs = 0L,
                nowMs = 10_000L,
                internetAvailable = false
            )
        )
        assertFalse(snap.isHealthy)
        assertTrue(snap.issues.any { it.contains("قاعدة SMS غير مختبرة") })
        assertTrue(snap.issues.any { it.contains("قاعدة الإشعارات غير مختبرة") })
        // The network line is advisory now: it explains, it never claims a send failed, and it never
        // holds the queue. The wording says the messages will still be attempted.
        assertTrue(snap.issues.any { it.contains("الرسائل هتتحاول") })
    }

    @Test
    fun captureErrorOutcomeProducesReadableArabicReason() {
        val decision = CaptureDecision(
            packageName = "com.bank",
            appLabel = "بنك",
            title = "إيداع",
            outcome = CaptureOutcome.CAPTURE_ERROR,
            detail = "RuntimeException",
            timestampMs = 1L
        )
        assertFalse(decision.forwarded)
        assertTrue(decision.reasonArabic().contains("خطأ"))
    }

    @Test
    fun smsNotificationResolvesBoxNameFromConversationTitleOrTitleOrSender() {
        val fromConversation = com.example.sms.NotificationMessageExtractor.resolveBoxName(
            conversationTitle = "VF-Cash",
            title = "الرسائل",
            messagingLines = emptyList(),
            appLabel = "الرسائل"
        )
        assertEquals("VF-Cash", fromConversation)
        assertEquals(
            "صندوق: VF-Cash",
            com.example.sms.NotificationMessageExtractor.formatSenderLabel("الرسائل", fromConversation, true)
        )

        val fromTitle = com.example.sms.NotificationMessageExtractor.resolveBoxName(
            conversationTitle = "",
            title = "CIB",
            messagingLines = emptyList(),
            appLabel = "الرسائل"
        )
        assertEquals("CIB", fromTitle)

        val fromMessagingSender = com.example.sms.NotificationMessageExtractor.resolveBoxName(
            conversationTitle = "",
            title = "الرسائل",
            messagingLines = listOf(com.example.sms.NotificationMessageExtractor.MessageLine("OrangeCash", "تم الإيداع")),
            appLabel = "الرسائل"
        )
        assertEquals("OrangeCash", fromMessagingSender)

        val fallbackEmpty = com.example.sms.NotificationMessageExtractor.resolveBoxName(
            conversationTitle = "",
            title = "الرسائل",
            messagingLines = emptyList(),
            appLabel = "الرسائل"
        )
        assertEquals("", fallbackEmpty)
        assertEquals(
            "إشعار: الرسائل",
            com.example.sms.NotificationMessageExtractor.formatSenderLabel("الرسائل", fallbackEmpty, true)
        )

        assertEquals(
            "أحمد",
            com.example.sms.NotificationMessageExtractor.formatSenderLabel("واتساب", "أحمد", false)
        )
    }

    @Test
    fun hasEnabledTelegramBotIgnoresDisabledBotsAndStaleFlagWhenStoreExists() {
        val disabledBot = telegramBot("disabled").copy(enabled = false)
        val cfgDisabled = healthyConfig().copy(
            hasDestinationStore = true,
            destinations = listOf(disabledBot),
            telegramConnected = true
        )
        assertFalse(cfgDisabled.hasEnabledTelegramBot)
        assertFalse(cfgDisabled.isTelegramReady)

        val cfgEmpty = healthyConfig().copy(
            hasDestinationStore = true,
            destinations = emptyList(),
            telegramConnected = true
        )
        assertFalse(cfgEmpty.hasEnabledTelegramBot)
        assertFalse(cfgEmpty.isTelegramReady)

        val cfgEnabled = cfgDisabled.copy(destinations = listOf(telegramBot("active").copy(enabled = true)))
        assertTrue(cfgEnabled.hasEnabledTelegramBot)
        assertTrue(cfgEnabled.isTelegramReady)
    }

    @Test
    fun perBotSmsScopeSatisfiesSmsReadinessEvenWhenGlobalSectionIsBlank() {
        val botWithSmsFilter = telegramBot("sms_bot").copy(
            acceptSms = true,
            smsSectionFilter = "VF-Cash"
        )
        val cfg = healthyConfig().copy(
            sectionName = "",
            matchMode = com.example.data.SectionMatchMode.SENDER_ONLY,
            smsRuleVerified = true,
            notificationForwardingEnabled = false,
            destinations = listOf(botWithSmsFilter)
        )
        assertTrue(cfg.hasBotSmsScope)
        assertTrue(cfg.isSmsSourceReady)

        val report = AppReadinessEvaluator.evaluate(
            AppReadinessInput(
                config = cfg,
                permissions = allPermissions(),
                licenseActive = true,
                offlineEdition = true,
                offlineExpiresAtMs = 1_000_000L + 30L * 24L * 60L * 60L * 1000L,
                securityAudit = null,
                listenerConnected = true,
                serviceRunning = true,
                internetAvailable = true,
                queuedCount = 0,
                droppedCount = 0,
                lastDispatchError = null,
                nowMs = 1_000_000L
            )
        )
        assertFalse(report.issues.any { it.id == "sms_section_empty" })

        val disabledCfg = cfg.copy(destinations = listOf(botWithSmsFilter.copy(enabled = false)))
        assertFalse(disabledCfg.hasBotSmsScope)
        assertFalse(disabledCfg.isSmsSourceReady)
    }
}
