package com.example

import com.example.data.ChannelSelection
import com.example.data.DispatchDestination
import com.example.data.ForwardingConfig
import com.example.sms.GateItem
import com.example.sms.PermissionGatePolicy
import com.example.sms.PermissionsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gate is the first thing she sees, so it has to be both honest and complete.
 *
 * Honest: nothing is asked for that the app does not use, and a permission the phone does not have
 * is not shown at all. Complete: one missing row keeps the card open, because a half-granted phone
 * forwards nothing and she would have no idea why.
 */
class PermissionGatePolicyTest {

    private fun grantedAll() = PermissionsSnapshot(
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
    fun aFullyGrantedPhoneIsComplete() {
        val rows = PermissionGatePolicy.rows(grantedAll(), sdkInt = 34)
        assertTrue(PermissionGatePolicy.isComplete(rows))
        assertTrue(PermissionGatePolicy.missing(rows).isEmpty())
        assertEquals("كل الصلاحيات ممنوحة.", PermissionGatePolicy.summaryArabic(rows))
    }

    @Test
    fun oneMissingRowKeepsTheGateClosed() {
        val rows = PermissionGatePolicy.rows(grantedAll().copy(sendSms = false), sdkInt = 34)
        assertFalse(PermissionGatePolicy.isComplete(rows))
        assertEquals(1, PermissionGatePolicy.missing(rows).size)
        assertEquals(GateItem.SEND_SMS, PermissionGatePolicy.missing(rows).first().item)
        assertEquals("تبقّى صلاحية واحدة: إرسال الرسائل", PermissionGatePolicy.summaryArabic(rows))
    }

    @Test
    fun everyRowTheAppActuallyUsesIsInTheList() {
        val items = PermissionGatePolicy.rows(grantedAll(), sdkInt = 34).map { it.item }
        assertEquals(
            listOf(
                GateItem.NOTIFICATION_ACCESS,
                GateItem.ACCESSIBILITY_CAPTURE,
                GateItem.NOTIFICATION_POLICY,
                GateItem.RECEIVE_SMS,
                GateItem.READ_SMS,
                GateItem.SEND_SMS,
                GateItem.RECEIVE_MMS,
                GateItem.PHONE_STATE,
                GateItem.READ_PHONE_NUMBERS,
                GateItem.READ_CONTACTS,
                GateItem.POST_NOTIFICATIONS,
                GateItem.BATTERY_EXEMPT,
                GateItem.BACKGROUND_UNRESTRICTED,
                GateItem.BACKGROUND_DATA,
                GateItem.AUTO_REVOKE_EXEMPT,
                GateItem.USAGE_STATS,
                GateItem.WRITE_SETTINGS,
                GateItem.EXACT_ALARM,
                GateItem.FULL_SCREEN_INTENT,
                GateItem.SYSTEM_ALERT_WINDOW
            ),
            items
        )
    }

    @Test
    fun theNotificationPermissionIsOnlyAskedForWhereItExists() {
        val old = PermissionGatePolicy.rows(grantedAll(), sdkInt = 25).map { it.item }
        assertFalse(old.contains(GateItem.POST_NOTIFICATIONS))
        assertFalse(old.contains(GateItem.READ_PHONE_NUMBERS))
        assertFalse(old.contains(GateItem.EXACT_ALARM))
        assertFalse(old.contains(GateItem.FULL_SCREEN_INTENT))
        val modern = PermissionGatePolicy.rows(grantedAll(), sdkInt = 34).map { it.item }
        assertTrue(modern.contains(GateItem.POST_NOTIFICATIONS))
        assertTrue(modern.contains(GateItem.READ_PHONE_NUMBERS))
        assertTrue(modern.contains(GateItem.EXACT_ALARM))
        assertTrue(modern.contains(GateItem.FULL_SCREEN_INTENT))
    }

    @Test
    fun antiSleepRowsAreGatedByApiLevelAndKeepStartupBlockedUntilGranted() {
        val api26 = PermissionGatePolicy.rows(grantedAll(), sdkInt = 26).map { it.item }
        assertFalse(api26.contains(GateItem.BACKGROUND_UNRESTRICTED))
        assertTrue(api26.contains(GateItem.BACKGROUND_DATA))
        assertFalse(api26.contains(GateItem.AUTO_REVOKE_EXEMPT))

        val api29 = PermissionGatePolicy.rows(grantedAll(), sdkInt = 29).map { it.item }
        assertTrue(api29.contains(GateItem.BACKGROUND_UNRESTRICTED))
        assertFalse(api29.contains(GateItem.AUTO_REVOKE_EXEMPT))

        val api30 = PermissionGatePolicy.rows(grantedAll(), sdkInt = 30).map { it.item }
        assertTrue(api30.contains(GateItem.AUTO_REVOKE_EXEMPT))

        val config = ForwardingConfig()
        assertFalse(
            PermissionGatePolicy.isComplete(
                PermissionGatePolicy.startupRows(grantedAll().copy(backgroundUnrestricted = false), sdkInt = 34, config)
            )
        )
        assertFalse(
            PermissionGatePolicy.isComplete(
                PermissionGatePolicy.startupRows(grantedAll().copy(backgroundDataAllowed = false), sdkInt = 34, config)
            )
        )
        assertFalse(
            PermissionGatePolicy.isComplete(
                PermissionGatePolicy.startupRows(grantedAll().copy(autoRevokeWhitelisted = false), sdkInt = 34, config)
            )
        )
    }

    @Test
    fun theSummaryCountsWhatIsLeft() {
        val rows = PermissionGatePolicy.rows(
            grantedAll().copy(readSms = false, receiveSms = false, notificationAccessGranted = false),
            sdkInt = 34
        )
        assertEquals("تبقّى 3 صلاحيات", PermissionGatePolicy.summaryArabic(rows))
    }

    @Test
    fun startupRequestsNotificationAccessEvenBeforeChannelsAreToggledWhileAllowsForwardingStaysPerChannel() {
        val permissions = grantedAll().copy(sendSms = false, readPhoneState = false, notificationAccessGranted = false)
        val config = ForwardingConfig(channelSelection = ChannelSelection.TELEGRAM_ONLY)
        assertFalse(PermissionGatePolicy.isComplete(PermissionGatePolicy.startupRows(permissions, sdkInt = 34, config)))
        assertTrue(PermissionGatePolicy.allowsForwarding(config, permissions))
        assertFalse(PermissionGatePolicy.allowsForwarding(config, permissions.copy(readSms = false)))
        assertFalse(PermissionGatePolicy.allowsForwarding(config, permissions.copy(receiveSms = false)))
        assertFalse(PermissionGatePolicy.allowsForwarding(config.copy(notificationForwardingEnabled = true), permissions))
        assertFalse(PermissionGatePolicy.allowsForwarding(config.copy(channelSelection = ChannelSelection.BOTH), permissions))
    }

    @Test
    fun disabledSmsDestinationDoesNotBlockEnabledTelegramDestination() {
        val phone = "01000000000"
        val sms = DispatchDestination.sms(phone)
        val telegram = DispatchDestination.telegram("test-bot", "10", "test", "test")
        val config = ForwardingConfig(
            channelSelection = ChannelSelection.BOTH,
            hasDestinationStore = true,
            destinations = listOf(sms.copy(enabled = false), telegram),
            targetPhoneNumber = phone,
            targetVerified = true
        )
        val permissions = grantedAll().copy(sendSms = false)
        assertTrue(PermissionGatePolicy.allowsForwarding(config, permissions))
        assertFalse(PermissionGatePolicy.allowsForwarding(config.copy(destinations = listOf(sms, telegram)), permissions))
    }

    @Test
    fun aRuntimeRowAndASettingsRowGoToDifferentPlaces() {
        assertEquals(
            android.Manifest.permission.SEND_SMS,
            com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.SEND_SMS)
        )
        assertEquals(null, com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.NOTIFICATION_ACCESS))
        assertEquals(null, com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.BATTERY_EXEMPT))
        assertEquals(null, com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.BACKGROUND_UNRESTRICTED))
        assertEquals(null, com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.BACKGROUND_DATA))
        assertEquals(null, com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.AUTO_REVOKE_EXEMPT))
    }

    @Test
    fun wizardSequenceBatchesRuntimeThenSettingsThenNotificationUnlock() {
        val missingAll = grantedAll().copy(
            receiveSms = false,
            readSms = false,
            postNotifications = false,
            batteryOptimizationIgnored = false,
            backgroundDataAllowed = false,
            notificationAccessGranted = false
        )
        val step1 = com.example.sms.PermissionWizardPolicy.nextStep(
            PermissionGatePolicy.rows(missingAll, sdkInt = 34)
        )
        assertTrue(step1 is com.example.sms.WizardStep.RuntimeBatch)
        assertEquals(
            listOf(GateItem.RECEIVE_SMS, GateItem.READ_SMS, GateItem.POST_NOTIFICATIONS),
            (step1 as com.example.sms.WizardStep.RuntimeBatch).items
        )

        val afterRuntime = missingAll.copy(receiveSms = true, readSms = true, postNotifications = true)
        val step2 = com.example.sms.PermissionWizardPolicy.nextStep(
            PermissionGatePolicy.rows(afterRuntime, sdkInt = 34)
        )
        assertTrue(step2 is com.example.sms.WizardStep.SettingsStep)
        assertEquals(GateItem.NOTIFICATION_ACCESS, (step2 as com.example.sms.WizardStep.SettingsStep).row.item)

        val afterNotifAccess = afterRuntime.copy(
            notificationAccessGranted = true,
            accessibilityCaptureGranted = false
        )
        val step3 = com.example.sms.PermissionWizardPolicy.nextStep(
            PermissionGatePolicy.rows(afterNotifAccess, sdkInt = 34)
        )
        assertTrue(step3 is com.example.sms.WizardStep.SettingsStep)
        assertEquals(GateItem.ACCESSIBILITY_CAPTURE, (step3 as com.example.sms.WizardStep.SettingsStep).row.item)

        val step4 = com.example.sms.PermissionWizardPolicy.nextStep(
            PermissionGatePolicy.rows(afterNotifAccess.copy(accessibilityCaptureGranted = true), sdkInt = 34)
        )
        assertTrue(step4 is com.example.sms.WizardStep.SettingsStep)
        assertEquals(GateItem.BATTERY_EXEMPT, (step4 as com.example.sms.WizardStep.SettingsStep).row.item)

        val onlyNotifLeft = grantedAll().copy(notificationAccessGranted = false)
        val notifFirst = com.example.sms.PermissionWizardPolicy.nextStep(
            PermissionGatePolicy.rows(onlyNotifLeft, sdkInt = 34),
            triedNotificationAccess = false
        )
        assertTrue(notifFirst is com.example.sms.WizardStep.SettingsStep)
        assertEquals(GateItem.NOTIFICATION_ACCESS, (notifFirst as com.example.sms.WizardStep.SettingsStep).row.item)

        val notifSecond = com.example.sms.PermissionWizardPolicy.nextStep(
            PermissionGatePolicy.rows(onlyNotifLeft, sdkInt = 34),
            triedNotificationAccess = true
        )
        assertTrue(notifSecond is com.example.sms.WizardStep.NotificationRestrictedUnlock)

        assertEquals(
            null,
            com.example.sms.PermissionWizardPolicy.nextStep(PermissionGatePolicy.rows(grantedAll(), sdkInt = 34))
        )
    }
}
