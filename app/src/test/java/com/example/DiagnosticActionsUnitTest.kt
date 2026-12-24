package com.example

import com.example.data.ChannelSelection
import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode
import com.example.sms.DiagnosticAction
import com.example.sms.DiagnosticLevel
import com.example.sms.PermissionsSnapshot
import com.example.sms.SettingsAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticActionsUnitTest {

    private fun basePermissions() = PermissionsSnapshot(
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

    @Test
    fun missingSmsPermissionAttachesGrantAndAppInfoActions() {
        val (ok, diag) = SettingsAnalyzer.verifyAndAnalyzeSmsSave(
            smsEnabled = true,
            requestedSection = "VF-Cash",
            requestedMode = SectionMatchMode.SENDER_ONLY,
            inboxMatchCount = 0,
            sampleSender = "",
            sampleBody = "",
            permissions = basePermissions().copy(readSms = false, receiveSms = false)
        )
        assertFalse(ok)
        assertEquals(DiagnosticLevel.FAILED, diag.level)
        assertTrue(diag.actions.contains(DiagnosticAction.GRANT_SMS_PERMISSIONS))
        assertTrue(diag.actions.contains(DiagnosticAction.OPEN_APP_INFO))
    }

    @Test
    fun missingNotificationAccessAttachesListenerAndAppInfoActions() {
        val (ok, diag) = SettingsAnalyzer.verifyAndAnalyzeNotificationSave(
            enabled = true,
            selectedPackages = setOf("com.whatsapp"),
            mode = NotificationFormatMode.ALL_FROM_APP,
            pattern = "",
            sampleTitle = "",
            sampleBody = "",
            permissions = basePermissions().copy(notificationAccessGranted = false)
        )
        assertFalse(ok)
        assertEquals(DiagnosticLevel.FAILED, diag.level)
        assertTrue(diag.actions.contains(DiagnosticAction.OPEN_NOTIFICATION_ACCESS))
        assertTrue(diag.actions.contains(DiagnosticAction.OPEN_APP_INFO))
    }

    @Test
    fun serviceToggleFailureAndWarningsAttachExactFixActions() {
        val cfg = ForwardingConfig(
            smsForwardingEnabled = true,
            notificationForwardingEnabled = true,
            channelSelection = ChannelSelection.SMS_ONLY
        )
        val failDiag = SettingsAnalyzer.analyzeServiceToggle(
            enableRequested = true,
            persisted = cfg,
            permissions = basePermissions().copy(
                sendSms = false,
                readSms = false,
                notificationAccessGranted = false
            )
        )
        assertEquals(DiagnosticLevel.FAILED, failDiag.level)
        assertTrue(failDiag.actions.contains(DiagnosticAction.GRANT_SEND_SMS))
        assertTrue(failDiag.actions.contains(DiagnosticAction.GRANT_SMS_PERMISSIONS))
        assertTrue(failDiag.actions.contains(DiagnosticAction.OPEN_NOTIFICATION_ACCESS))

        val warnDiag = SettingsAnalyzer.analyzeServiceToggle(
            enableRequested = true,
            persisted = cfg.copy(
                isForwardingEnabled = true,
                smsRuleVerified = true,
                notificationRuleVerified = true,
                notificationCaptureAll = true,
                targetPhoneNumber = "01012345678",
                targetVerified = true
            ),
            permissions = basePermissions().copy(
                batteryOptimizationIgnored = false,
                backgroundDataAllowed = false
            )
        )
        assertEquals(DiagnosticLevel.WARNING, warnDiag.level)
        assertTrue(warnDiag.actions.contains(DiagnosticAction.OPEN_BATTERY_EXEMPT))
        assertTrue(warnDiag.actions.contains(DiagnosticAction.OPEN_BACKGROUND_DATA))
        assertTrue(warnDiag.actions.contains(DiagnosticAction.OPEN_OEM_AUTOSTART))
    }

    @Test
    fun oemRestrictedSettingsGuideCoversInfinixAndAllMajorBrands() {
        val brands = listOf(
            "Infinix", "TECNO", "itel", "Xiaomi", "Redmi",
            "Samsung", "OPPO", "realme", "OnePlus", "vivo", "HUAWEI", "HONOR", "Google"
        )
        for (brand in brands) {
            val guide = com.example.sms.BackgroundImmunityHelper.getOemGuideForManufacturer(brand, false)
            assertTrue("Missing background guide for $brand", guide.instructionArabic.isNotBlank())
            assertTrue("Missing restricted-settings guide for $brand", guide.restrictedSettingsHintArabic.isNotBlank())
        }
        val infinix = com.example.sms.BackgroundImmunityHelper.getOemGuideForManufacturer("Infinix", true)
        assertTrue(infinix.manufacturerDisplay.contains("إنفنكس"))
    }
}
