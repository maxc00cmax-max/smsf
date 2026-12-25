package com.example

import com.example.sms.SetupCommandHelper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupCommandHelperTest {

    @Test
    fun oneShotCommandConfiguresVerifiesAndCleansUp() {
        val cmd = SetupCommandHelper.buildOneShotTermuxCommand(
            packageName = "com.aistudio.hisnsms.v8k4m2",
            listenerClassName = "com.example.sms.NotificationRelayService",
            activityClassName = "com.example.MainActivity"
        )

        assertTrue(cmd.contains("PKG=\"com.aistudio.hisnsms.v8k4m2\""))
        assertTrue(cmd.contains("SVC=\"com.aistudio.hisnsms.v8k4m2/com.example.sms.NotificationRelayService\""))
        assertTrue(cmd.contains("ACT=\"com.aistudio.hisnsms.v8k4m2/com.example.MainActivity\""))

        assertTrue(cmd.contains("ACCESS_RESTRICTED_SETTINGS allow"))
        assertTrue(cmd.contains("RUN_IN_BACKGROUND allow"))
        assertTrue(cmd.contains("RUN_ANY_IN_BACKGROUND allow"))
        assertTrue(cmd.contains("AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore"))
        assertTrue(cmd.contains("USE_FULL_SCREEN_INTENT allow"))
        assertTrue(cmd.contains("allow_listener"))
        assertTrue(cmd.contains("deviceidle whitelist"))
        assertTrue(cmd.contains("set-standby-bucket"))
        assertTrue(cmd.contains("adb mdns services"))
        assertTrue(cmd.contains("trap cleanup EXIT"))
        assertTrue(cmd.contains("am start -n"))

        // Verification checks and leftover cleanup
        assertTrue(cmd.contains("[OK] App running"))
        assertTrue(cmd.contains("adb disconnect"))
        assertTrue(cmd.contains("adb kill-server"))
        assertTrue(cmd.contains("rm -rf ~/.android"))
        assertTrue(cmd.contains("pkg uninstall -y android-tools"))
        assertTrue(cmd.contains("apt-get clean"))

        // Ensure no garbled Arabic prompts inside Termux script
        assertFalse(cmd.any { it in '\u0600'..'\u06FF' })

        // Ensure awk expression rendered valid bash without Kotlin interpolation leaks
        assertTrue(cmd.contains("awk -F= \"/(userId|appId)=/{print \\\$2; exit}\""))
        assertFalse(cmd.contains("\${'$'}"))
        assertFalse(cmd.contains("'$'"))
    }

    @Test
    fun oneShotCommandStripsSingleQuotesToPreventBreakingShell() {
        val cmd = SetupCommandHelper.buildOneShotTermuxCommand(
            packageName = "com.example.'bad",
            listenerClassName = "com.example.'Svc",
            activityClassName = "com.example.'Act"
        )

        assertTrue(cmd.contains("PKG=\"com.example.bad\""))
        assertTrue(cmd.contains("SVC=\"com.example.bad/com.example.Svc\""))
        assertTrue(cmd.contains("ACT=\"com.example.bad/com.example.Act\""))
    }

    @Test
    fun formatFreedBytesArabicCoversAllRanges() {
        assertTrue(SetupCommandHelper.formatFreedBytesArabic(0L).contains("0 بايت"))
        assertTrue(SetupCommandHelper.formatFreedBytesArabic(512L).contains("512 بايت"))
        assertTrue(SetupCommandHelper.formatFreedBytesArabic(2048L).contains("2 كيلوبايت"))
        assertTrue(SetupCommandHelper.formatFreedBytesArabic(2L * 1024L * 1024L).contains("2.0 ميجابايت"))
    }
}
