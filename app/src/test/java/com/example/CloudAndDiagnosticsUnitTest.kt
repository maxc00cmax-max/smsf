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
}
