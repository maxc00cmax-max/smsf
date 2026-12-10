package com.example

import com.example.data.ForwardingConfig
import com.example.data.NotificationCapturePolicy
import com.example.data.NotificationCaptureRule
import com.example.data.NotificationFormatMode
import com.example.sms.PermissionsSnapshot
import com.example.sms.SettingsAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Read every app" is a mode of its own, not a shortcut for selecting everything.
 *
 * The two ways to get it wrong are the ones these tests pin: reading nothing because the selection
 * is empty, and reading an app the shop deliberately left out. Capture-all must win over the list,
 * and turning it off must leave the list exactly as it was.
 */
class NotificationCaptureAllTest {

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
    fun ongoingNotificationsAreCapturedUnlessTheShopTurnsThemOff() {
        assertTrue("banks and delivery apps post ongoing notifications", ForwardingConfig().notificationCaptureOngoing)
        assertFalse(ForwardingConfig(notificationCaptureOngoing = false).notificationCaptureOngoing)
    }

    @Test
    fun captureAllWinsOverAnEmptySelection() {
        assertTrue(NotificationCaptureRule.allowsPackage(true, emptySet(), "com.bank.app"))
    }

    @Test
    fun captureAllWinsOverASelectionThatLeavesAnAppOut() {
        assertTrue(NotificationCaptureRule.allowsPackage(true, setOf("com.bank.app"), "com.whatsapp"))
    }

    @Test
    fun withCaptureAllOffTheSelectionIsTheWholeRule() {
        assertTrue(NotificationCaptureRule.allowsPackage(false, setOf("com.bank.app"), "com.bank.app"))
        assertFalse(NotificationCaptureRule.allowsPackage(false, setOf("com.bank.app"), "com.whatsapp"))
        assertFalse(NotificationCaptureRule.allowsPackage(false, emptySet(), "com.bank.app"))
    }

    @Test
    fun aBlankPackageIsNeverReadWhateverTheMode() {
        assertFalse(NotificationCaptureRule.allowsPackage(true, setOf("com.bank.app"), ""))
        assertFalse(NotificationCaptureRule.allowsPackage(false, setOf("com.bank.app"), ""))
    }

    @Test
    fun theListenerSnapshotFollowsTheSameRule() {
        val all = NotificationCapturePolicy.Snapshot(enabled = true, packages = emptySet(), captureAll = true)
        assertTrue(all.allows("com.anything"))
        val off = NotificationCapturePolicy.Snapshot(enabled = false, packages = emptySet(), captureAll = true)
        assertFalse("the master switch still wins", off.allows("com.anything"))
        val chosen = NotificationCapturePolicy.Snapshot(enabled = true, packages = setOf("com.bank.app"))
        assertFalse(chosen.allows("com.whatsapp"))
    }

    @Test
    fun captureAllMakesTheNotificationSourceReadyWithNoSelection() {
        val config = ForwardingConfig(
            notificationForwardingEnabled = true,
            notificationPackages = emptySet(),
            notificationCaptureAll = true,
            notificationFormatMode = NotificationFormatMode.ALL_FROM_APP,
            notificationRuleVerified = true
        )
        assertTrue(config.isNotificationSourceReady)
        assertFalse("the same config without the switch is not ready", config.copy(notificationCaptureAll = false).isNotificationSourceReady)
        assertEquals("كل التطبيقات", config.notificationScopeLabel())
        assertEquals("0 تطبيق", config.copy(notificationCaptureAll = false).notificationScopeLabel())
    }

    @Test
    fun theSaveTestAcceptsCaptureAllWithNoSelection() {
        val (verified, diagnostic) = SettingsAnalyzer.verifyAndAnalyzeNotificationSave(
            enabled = true,
            selectedPackages = emptySet(),
            captureAll = true,
            mode = NotificationFormatMode.ALL_FROM_APP,
            pattern = "",
            sampleTitle = "",
            sampleBody = "",
            permissions = fullPermissions()
        )
        assertTrue(verified)
        assertEquals(com.example.sms.DiagnosticLevel.SUCCESS, diagnostic.level)
        assertTrue(diagnostic.summaryArabic.contains("كل التطبيقات"))
    }

    @Test
    fun theSaveTestStillRefusesAnEmptySelectionWithoutCaptureAll() {
        val (verified, diagnostic) = SettingsAnalyzer.verifyAndAnalyzeNotificationSave(
            enabled = true,
            selectedPackages = emptySet(),
            captureAll = false,
            mode = NotificationFormatMode.ALL_FROM_APP,
            pattern = "",
            sampleTitle = "",
            sampleBody = "",
            permissions = fullPermissions()
        )
        assertFalse(verified)
        assertEquals(com.example.sms.DiagnosticLevel.FAILED, diagnostic.level)
    }

    @Test
    fun theSampleStillHasToMatchThePatternInCaptureAllMode() {
        val (verified, _) = SettingsAnalyzer.verifyAndAnalyzeNotificationSave(
            enabled = true,
            selectedPackages = emptySet(),
            captureAll = true,
            mode = NotificationFormatMode.CONTAINS_KEYWORD,
            pattern = "حوالة",
            sampleTitle = "رسالة",
            sampleBody = "لا يوجد مبلغ هنا",
            permissions = fullPermissions()
        )
        assertFalse(verified)
    }
}
