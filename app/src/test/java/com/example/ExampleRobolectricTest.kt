package com.example

import com.example.data.ForwardingConfig
import com.example.data.NotificationFormatMode
import com.example.data.SectionMatchMode
import com.example.sms.NotificationMatcher
import com.example.sms.PermissionsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleRobolectricTest {

    @Test
    fun `permissions snapshot tracks full 24-7 background immunity readiness`() {
        val partial = PermissionsSnapshot(
            readSms = true,
            receiveSms = true,
            sendSms = true,
            readPhoneState = true,
            postNotifications = true,
            notificationAccessGranted = true,
            batteryOptimizationIgnored = false,
            autoRevokeWhitelisted = false,
            backgroundUnrestricted = false,
            backgroundDataAllowed = false
        )
        assertTrue(partial.allSmsCoreGranted)
        assertFalse(partial.allSystemImmunityGranted)
        // 9 of the 13 permissions the app still asks for: 9 * 100 / 13 = 69.
        assertEquals(69, partial.readinessPercent)

        val almostFull = partial.copy(
            batteryOptimizationIgnored = true,
            autoRevokeWhitelisted = true
        )
        assertFalse(almostFull.allSystemImmunityGranted)
        // 11 of 13: 11 * 100 / 13 = 84.
        assertEquals(84, almostFull.readinessPercent)

        val full = almostFull.copy(
            backgroundUnrestricted = true,
            backgroundDataAllowed = true
        )
        // The accessibility backup engine is its own opt-in row, not part of the immunity total.
        assertTrue(full.copy(accessibilityCaptureGranted = false).allSystemImmunityGranted)
        assertEquals(100, full.readinessPercent)
    }

    @Test
    fun `forwarding config requires verified settings before ready`() {
        val unverified = ForwardingConfig(
            smsForwardingEnabled = true,
            sectionName = "VF-Cash",
            matchMode = SectionMatchMode.SENDER_ONLY,
            smsRuleVerified = false,
            targetPhoneNumber = "01012345678",
            targetVerified = false
        )
        assertFalse(unverified.isReadyToForward)

        val verifiedSms = unverified.copy(smsRuleVerified = true, targetVerified = true)
        assertTrue(verifiedSms.isReadyToForward)

        val verifiedNotifOnly = ForwardingConfig(
            smsForwardingEnabled = false,
            notificationForwardingEnabled = true,
            notificationPackages = setOf("com.whatsapp"),
            notificationFormatMode = NotificationFormatMode.CONTAINS_KEYWORD,
            notificationPattern = "تحويل|إيداع",
            notificationRuleVerified = true,
            targetPhoneNumber = "+201012345678",
            targetVerified = true
        )
        assertTrue(verifiedNotifOnly.isReadyToForward)
    }

    @Test
    fun `notification matcher supports keyword, regex, all, and validates syntax`() {
        assertNull(NotificationMatcher.validatePattern(NotificationFormatMode.ALL_FROM_APP, ""))
        assertNotNull(NotificationMatcher.validatePattern(NotificationFormatMode.CONTAINS_KEYWORD, "  "))
        assertNotNull(NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "[unclosed("))
        assertNull(NotificationMatcher.validatePattern(NotificationFormatMode.REGEX_PATTERN, "\\d{4,6}"))

        val pkgs = setOf("com.bank.app", "com.whatsapp")
        assertTrue(
            NotificationMatcher.matches(
                selectedPackages = pkgs,
                mode = NotificationFormatMode.CONTAINS_KEYWORD,
                pattern = "إيداع|تحويل",
                packageName = "com.whatsapp",
                title = "تنبيه",
                body = "تم ايداع 500 جنيه"
            )
        )
        assertFalse(
            NotificationMatcher.matches(
                selectedPackages = pkgs,
                mode = NotificationFormatMode.ALL_FROM_APP,
                pattern = "",
                packageName = "com.other.app",
                title = "رسالة",
                body = "محتوى"
            )
        )
        assertTrue(
            NotificationMatcher.matches(
                selectedPackages = pkgs,
                mode = NotificationFormatMode.REGEX_PATTERN,
                pattern = "OTP\\s*:\\s*\\d{6}",
                packageName = "com.bank.app",
                title = "رمز",
                body = "Your OTP: 482910"
            )
        )
    }
}
