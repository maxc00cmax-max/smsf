package com.example

import android.telephony.SmsManager
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode
import com.example.data.cloud.CloudRepository
import com.example.data.cloud.SupportConfigModel
import com.example.sms.DiagnosticLevel
import com.example.sms.PermissionsSnapshot
import com.example.sms.SettingsAnalyzer
import com.example.sms.SimSlotInfo
import com.example.sms.SmsFailureNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAndDiagnosticsUnitTest {

    private fun fullPermissions() = PermissionsSnapshot(
        readSms = true,
        receiveSms = true,
        sendSms = true,
        readPhoneState = true,
        postNotifications = true,
        notificationAccessGranted = true,
        batteryOptimizationIgnored = true,
        autoRevokeWhitelisted = true
    )

    @Test
    fun `telegram url normalizer handles handles, t_me links, and rejects unsafe schemes`() {
        assertEquals("https://t.me/hisn_support", SupportConfigModel.normalizeTelegramUrl("@hisn_support"))
        assertEquals("https://t.me/hisn_support", SupportConfigModel.normalizeTelegramUrl("t.me/hisn_support"))
        assertEquals("https://t.me/hisn_support", SupportConfigModel.normalizeTelegramUrl("http://t.me/hisn_support"))
        assertTrue(SupportConfigModel.isValidTelegramUrl("https://t.me/hisn_support"))
        assertTrue(SupportConfigModel.isValidTelegramUrl(""))
        assertFalse(SupportConfigModel.isValidTelegramUrl("https://evil.example.com/abc"))
    }

    @Test
    fun `token sha256 produces deterministic 64-char hex id`() {
        val h1 = CloudRepository.tokenSha256("  HF1.SAMPLE_TOKEN_123  ")
        val h2 = CloudRepository.tokenSha256("HF1.SAMPLE_TOKEN_123")
        assertEquals(64, h1.length)
        assertEquals(h1, h2)
    }

    @Test
    fun `settings analyzer enforces mandatory verification for target, sms, notifications, and toggle`() {
        val sim1 = SimSlotInfo(subscriptionId = 2, slotIndex = 1, displayName = "Vodafone", carrierName = "Vodafone")
        val persistedGood = ForwardingConfig(
            smsForwardingEnabled = true,
            sectionName = "VF-Cash",
            matchMode = SectionMatchMode.SENDER_ONLY,
            smsRuleVerified = true,
            targetPhoneNumber = "01012345678",
            preferredSubscriptionId = 2,
            targetVerified = true,
            isForwardingEnabled = true,
            includeSenderHeader = true
        )

        val (phoneVerified, okPhone) = SettingsAnalyzer.analyzeTargetPhoneAndSimSave(
            requestedPhone = "01012345678",
            requestedSubId = 2,
            includeHeader = true,
            persisted = persistedGood,
            permissions = fullPermissions(),
            activeSims = listOf(sim1)
        )
        assertTrue(phoneVerified)
        assertEquals(DiagnosticLevel.SUCCESS, okPhone.level)

        val (badPhoneVerified, badPhone) = SettingsAnalyzer.analyzeTargetPhoneAndSimSave(
            requestedPhone = "123",
            requestedSubId = 2,
            includeHeader = true,
            persisted = persistedGood,
            permissions = fullPermissions(),
            activeSims = listOf(sim1)
        )
        assertFalse(badPhoneVerified)
        assertEquals(DiagnosticLevel.FAILED, badPhone.level)

        val (notifVerified, notifOk) = SettingsAnalyzer.verifyAndAnalyzeNotificationSave(
            enabled = true,
            selectedPackages = setOf("com.whatsapp"),
            mode = NotificationFormatMode.CONTAINS_KEYWORD,
            pattern = "حوالة",
            sampleTitle = "واتساب",
            sampleBody = "تم استلام حوالة جديدة",
            permissions = fullPermissions()
        )
        assertTrue(notifVerified)
        assertEquals(DiagnosticLevel.SUCCESS, notifOk.level)

        val (notifMissingSample, _) = SettingsAnalyzer.verifyAndAnalyzeNotificationSave(
            enabled = true,
            selectedPackages = setOf("com.whatsapp"),
            mode = NotificationFormatMode.CONTAINS_KEYWORD,
            pattern = "حوالة",
            sampleTitle = "",
            sampleBody = "",
            permissions = fullPermissions()
        )
        assertFalse(notifMissingSample)

        val blockedToggle = SettingsAnalyzer.analyzeServiceToggle(
            enableRequested = true,
            persisted = persistedGood.copy(smsRuleVerified = false, isForwardingEnabled = false),
            permissions = fullPermissions()
        )
        assertEquals(DiagnosticLevel.FAILED, blockedToggle.level)

        val partialPerms = fullPermissions().copy(batteryOptimizationIgnored = false)
        val warnToggle = SettingsAnalyzer.analyzeServiceToggle(
            enableRequested = true,
            persisted = persistedGood,
            permissions = partialPerms
        )
        assertEquals(DiagnosticLevel.WARNING, warnToggle.level)
        assertTrue(warnToggle.details.any { it.contains("البطارية") })
    }

    @Test
    fun `sms failure notifier identifies balance and carrier errors cleanly`() {
        assertTrue(SmsFailureNotifier.isLikelyBalanceOrPlanError(SmsManager.RESULT_ERROR_GENERIC_FAILURE))
        assertTrue(SmsFailureNotifier.isLikelyBalanceOrPlanError(SmsManager.RESULT_ERROR_LIMIT_EXCEEDED))
        assertFalse(SmsFailureNotifier.isLikelyBalanceOrPlanError(SmsManager.RESULT_ERROR_NO_SERVICE))

        val genericMsg = SmsFailureNotifier.mapCarrierErrorArabic(SmsManager.RESULT_ERROR_GENERIC_FAILURE)
        assertTrue(genericMsg.contains("رصيد"))
    }

    @Test
    fun `security repository blocks SSRF hosts, IP literals, non-https, queries, and ports`() {
        assertTrue(
            com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl(
                "https://us-central1-hisn-prod.cloudfunctions.net/api"
            )
        )
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("http://us-central1-hisn.cloudfunctions.net/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://169.254.169.254/latest"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://172.16.0.1/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://100.64.0.1/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://0x7f.0.0.1/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://[::1]/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://[fe80::1]/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://admin:pass@example.com/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://printer.local/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://db.internal/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://example.com:8443/api"))
        assertFalse(com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl("https://example.com/api?x=1"))
    }

    @Test
    fun `the cloudflare workers backend url is accepted by the field that has to hold it`() {
        // The backend moved off Firebase, and the URL is pasted by hand on the activation screen.
        // If the guard ever refuses a workers.dev host, nobody can configure a fresh install.
        assertTrue(
            com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl(
                "https://hisn-sms-api.hisn-sms.workers.dev"
            )
        )
        assertTrue(
            com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl(
                "https://hisn-sms-api.hisn-sms.workers.dev/"
            )
        )
        assertTrue(
            com.example.data.SecurityRepository.isSafePublicHttpsBaseUrl(
                "https://hisn-sms-api.hisn-sms.workers.dev/api"
            )
        )
    }

    @Test
    fun `notification matcher blocks ReDoS nested quantifiers and lookarounds while keeping real rules`() {
        assertTrue(
            com.example.sms.NotificationMatcher.validatePattern(
                NotificationFormatMode.REGEX_PATTERN,
                "(a+)+$"
            ) != null
        )
        assertTrue(
            com.example.sms.NotificationMatcher.validatePattern(
                NotificationFormatMode.REGEX_PATTERN,
                "(?=a)a+"
            ) != null
        )
        assertFalse(
            com.example.sms.NotificationMatcher.matches(
                selectedPackages = setOf("com.bank"),
                mode = NotificationFormatMode.REGEX_PATTERN,
                pattern = "(a+)+$",
                packageName = "com.bank",
                title = "Alert",
                body = "aaaaaaaaaaaaaaaaaaaaaaaaaaaa!"
            )
        )
        assertEquals(
            null,
            com.example.sms.NotificationMatcher.validatePattern(
                NotificationFormatMode.REGEX_PATTERN,
                "(تحويل|إيداع)\\s+\\d+"
            )
        )
        assertTrue(
            com.example.sms.NotificationMatcher.matches(
                selectedPackages = setOf("com.bank"),
                mode = NotificationFormatMode.REGEX_PATTERN,
                pattern = "(تحويل|إيداع)\\s+\\d+",
                packageName = "com.bank",
                title = "بنك",
                body = "تم تحويل 500 جنيه"
            )
        )
    }

    @Test
    fun `telegram url validator blocks path traversal and double slash injection`() {
        assertFalse(SupportConfigModel.isValidTelegramUrl("https://t.me/../../evil"))
        assertFalse(SupportConfigModel.isValidTelegramUrl("https://t.me//bypass"))
        assertTrue(SupportConfigModel.isValidTelegramUrl("https://t.me/hisn_support_01"))
    }

    @Test
    fun `settings analyzer rejects overly long phone numbers over 16 digits`() {
        val sim1 = SimSlotInfo(subscriptionId = 1, slotIndex = 0, displayName = "SIM1", carrierName = "Carrier")
        val (verified, diag) = SettingsAnalyzer.analyzeTargetPhoneAndSimSave(
            requestedPhone = "012345678901234567",
            requestedSubId = 1,
            includeHeader = true,
            persisted = ForwardingConfig(),
            permissions = fullPermissions(),
            activeSims = listOf(sim1)
        )
        assertFalse(verified)
        assertEquals(DiagnosticLevel.FAILED, diag.level)
    }

    @Test
    fun `a normal build keeps the licence gate on`() {
        // The ungated variant exists for one shop's pilot, built with -PlicenseGate=false. A
        // normal release must never ship without the gate, so this fails if the default flips.
        assertTrue(com.example.BuildConfig.LICENSE_GATE_ENABLED)
    }
}
