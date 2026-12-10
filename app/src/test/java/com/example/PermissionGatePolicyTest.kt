package com.example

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
        autoRevokeWhitelisted = true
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
                GateItem.RECEIVE_SMS,
                GateItem.READ_SMS,
                GateItem.SEND_SMS,
                GateItem.PHONE_STATE,
                GateItem.POST_NOTIFICATIONS,
                GateItem.BATTERY_EXEMPT
            ),
            items
        )
    }

    @Test
    fun theNotificationPermissionIsOnlyAskedForWhereItExists() {
        val old = PermissionGatePolicy.rows(grantedAll(), sdkInt = 30).map { it.item }
        assertFalse(old.contains(GateItem.POST_NOTIFICATIONS))
        val modern = PermissionGatePolicy.rows(grantedAll(), sdkInt = 33).map { it.item }
        assertTrue(modern.contains(GateItem.POST_NOTIFICATIONS))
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
    fun aRuntimeRowAndASettingsRowGoToDifferentPlaces() {
        assertEquals(
            android.Manifest.permission.SEND_SMS,
            com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.SEND_SMS)
        )
        assertEquals(null, com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.NOTIFICATION_ACCESS))
        assertEquals(null, com.example.sms.PermissionsHelper.runtimePermissionFor(GateItem.BATTERY_EXEMPT))
    }
}
