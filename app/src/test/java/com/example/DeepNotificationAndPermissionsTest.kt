package com.example

import android.Manifest
import android.app.Notification
import android.app.Person
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
import android.os.UserHandle
import android.provider.Settings
import android.service.notification.StatusBarNotification
import com.example.data.ChannelSelection
import com.example.data.ForwardingConfig
import com.example.sms.BackgroundImmunityHelper
import com.example.sms.GateItem
import com.example.sms.InstalledAppsHelper
import com.example.sms.NotificationAccessibilityService
import com.example.sms.NotificationMessageExtractor
import com.example.sms.NotificationRelayService
import com.example.sms.PermissionsHelper
import com.example.sms.PermissionGatePolicy
import com.example.sms.PermissionsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeepNotificationAndPermissionsTest {

    @Test
    fun `missingRuntimePermissions requests only the SMS, phone and notification permissions the app uses`() {
        val allMissing = PermissionsSnapshot(
            readSms = false,
            receiveSms = false,
            sendSms = false,
            readPhoneState = false,
            postNotifications = false,
            notificationAccessGranted = false,
            batteryOptimizationIgnored = false,
            autoRevokeWhitelisted = false,
            backgroundUnrestricted = false,
            backgroundDataAllowed = false,
            exactAlarmAllowed = false,
            fullScreenIntentAllowed = false,
            accessibilityCaptureGranted = false
        )
        assertEquals(0, allMissing.readinessPercent)
        assertFalse(allMissing.allSystemImmunityGranted)

        val missing = PermissionsHelper.missingRuntimePermissions(
            ForwardingConfig(
                smsForwardingEnabled = false,
                notificationForwardingEnabled = false,
                channelSelection = ChannelSelection.TELEGRAM_ONLY
            ),
            allMissing
        ).toSet()

        assertTrue(Manifest.permission.RECEIVE_SMS in missing)
        assertTrue(Manifest.permission.READ_SMS in missing)
        assertTrue(Manifest.permission.SEND_SMS in missing)
        assertTrue(Manifest.permission.READ_PHONE_STATE in missing)
        assertTrue(Manifest.permission.POST_NOTIFICATIONS in missing)
        assertEquals(
            setOf(
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.POST_NOTIFICATIONS
            ),
            missing
        )
    }

    @Test
    fun `all 13 special and runtime gate items map to runtime permission or system settings intent`() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals(13, GateItem.entries.size)
        for (item in GateItem.entries) {
            val runtime = PermissionsHelper.runtimePermissionFor(item)
            val intent = PermissionsHelper.settingsIntentFor(context, item)
            if (runtime != null) {
                assertNull("Runtime item $item should not also return a settings intent", intent)
            } else {
                assertNotNull("Settings item $item must return a settings intent", intent)
            }
        }
        assertEquals(
            Settings.ACTION_ACCESSIBILITY_SETTINGS,
            PermissionsHelper.settingsIntentFor(context, GateItem.ACCESSIBILITY_CAPTURE)?.action
        )
        assertEquals(
            Settings.ACTION_ACCESSIBILITY_SETTINGS,
            InstalledAppsHelper.buildAccessibilitySettingsIntent().action
        )
    }

    @Test
    fun `extractor reads Person sender_person, EXTRA_PEOPLE_LIST, WearableExtender pages, historic messages, and tickerText`() {
        val personMsg = Bundle().apply {
            putString("text", "تم تحويل ١٥٠٠ جنيه")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                putParcelable("sender_person", Person.Builder().setName("محفظة إنستاباي").build())
            }
        }
        val messagingExtras = Bundle().apply {
            putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf(personMsg))
        }
        val extracted = NotificationMessageExtractor.extractBody(messagingExtras)
        assertTrue(extracted.contains("محفظة إنستاباي: تم تحويل ١٥٠٠ جنيه"))

        val historicExtras = Bundle().apply {
            putParcelableArray(Notification.EXTRA_HISTORIC_MESSAGES, arrayOf(personMsg))
        }
        assertTrue(NotificationMessageExtractor.extractBody(historicExtras).contains("تم تحويل ١٥٠٠ جنيه"))

        val tickerOnly = NotificationMessageExtractor.extractBody(Bundle(), "إشعار عاجل من البنك")
        assertEquals("إشعار عاجل من البنك", tickerOnly)

        val summaryExtras = Bundle().apply {
            putCharSequence(Notification.EXTRA_SUMMARY_TEXT, "ملخص العملية 4421")
        }
        assertEquals("ملخص العملية 4421", NotificationMessageExtractor.extractBody(summaryExtras))

        val titleExtras = Bundle().apply {
            putCharSequence(Notification.EXTRA_TITLE_BIG, "تنبيه بنكي")
        }
        assertEquals("تنبيه بنكي", NotificationMessageExtractor.extractBestTitle(titleExtras, null))

        val peopleExtras = Bundle().apply {
            putParcelableArrayList(
                Notification.EXTRA_PEOPLE_LIST,
                arrayListOf(Person.Builder().setName("بنك مصر").build())
            )
        }
        assertEquals("بنك مصر", NotificationMessageExtractor.extractBestTitle(peopleExtras, null))

        val context = RuntimeEnvironment.getApplication()
        val pageNotification = Notification.Builder(context, "c")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentText("صفحة إضافية من الإشعار")
            .build()
        val wearableNotification = Notification.Builder(context, "c")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .extend(Notification.WearableExtender().addPage(pageNotification))
            .build()
        assertEquals("صفحة إضافية من الإشعار", NotificationMessageExtractor.extractBodyDeep(wearableNotification))
    }

    @Test
    fun `accessibility secondary engine extracts both full Notification parcelables and transient toast banners`() {
        val context = RuntimeEnvironment.getApplication()
        val notif = Notification.Builder(context, "c")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("تحويل وارد")
            .setContentText("تم استلام 2500 ج.م")
            .build()

        val parcelPayload = NotificationAccessibilityService.extractAccessibilityPayload(
            packageName = "com.instapay.app",
            notification = notif,
            eventTexts = emptyList(),
            captureOngoing = true,
            nowMs = 1_000L
        )
        assertNotNull(parcelPayload)
        assertEquals("تحويل وارد", parcelPayload?.title)
        assertEquals("تم استلام 2500 ج.م", parcelPayload?.fallbackBody)

        val toastPayload = NotificationAccessibilityService.extractAccessibilityPayload(
            packageName = "com.wallet.app",
            notification = null,
            eventTexts = listOf("تم إيداع 500 جنيه بنجاح"),
            captureOngoing = false,
            nowMs = 2_000L
        )
        assertNotNull(toastPayload)
        assertEquals("", toastPayload?.title)
        assertEquals("تم إيداع 500 جنيه بنجاح", toastPayload?.fallbackBody)

        val ongoingNotif = Notification.Builder(context, "c")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("جارٍ التشغيل")
            .setOngoing(true)
            .build()
        assertNull(
            NotificationAccessibilityService.extractAccessibilityPayload(
                packageName = "com.wallet.app",
                notification = ongoingNotif,
                eventTexts = emptyList(),
                captureOngoing = false,
                nowMs = 3_000L
            )
        )
    }

    @Test
    fun `orderActiveNotifications places child notifications before group summaries`() {
        val user = UserHandle.getUserHandleForUid(0)
        val summary = StatusBarNotification(
            "com.bank.app",
            "com.bank.app",
            1,
            null,
            0,
            0,
            0,
            Notification.Builder(RuntimeEnvironment.getApplication(), "c")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setGroup("grp")
                .setGroupSummary(true)
                .build(),
            user,
            100L
        )
        val childOlder = StatusBarNotification(
            "com.bank.app",
            "com.bank.app",
            2,
            null,
            0,
            0,
            0,
            Notification.Builder(RuntimeEnvironment.getApplication(), "c")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setGroup("grp")
                .build(),
            user,
            200L
        )
        val childNewer = StatusBarNotification(
            "com.bank.app",
            "com.bank.app",
            3,
            null,
            0,
            0,
            0,
            Notification.Builder(RuntimeEnvironment.getApplication(), "c")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setGroup("grp")
                .build(),
            user,
            300L
        )

        val ordered = NotificationRelayService.orderActiveNotifications(listOf(summary, childNewer, childOlder))
        assertEquals(listOf(2, 3, 1), ordered.map { it.id })
    }

    @Test
    fun `no removed permission is declared in the manifest or asked for on any path`() {
        val context = RuntimeEnvironment.getApplication()
        val removed = listOf(
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.ACCESS_NOTIFICATION_POLICY",
            "android.permission.EXPAND_STATUS_BAR",
            "android.permission.READ_CONTACTS",
            "android.permission.READ_PHONE_NUMBERS",
            "android.permission.RECEIVE_MMS",
            "android.permission.RECEIVE_WAP_PUSH",
            "android.permission.PACKAGE_USAGE_STATS",
            "android.permission.WRITE_SETTINGS"
        )
        val declared = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            ?.toList()
            .orEmpty()
        for (permission in removed) {
            assertFalse("$permission is still declared in the merged manifest", permission in declared)
        }

        // Nothing asks for them at runtime either, on the oldest and the newest supported SDK.
        val emptyConfig = ForwardingConfig(
            smsForwardingEnabled = true,
            notificationForwardingEnabled = true,
            channelSelection = ChannelSelection.TELEGRAM_ONLY
        )
        for (sdkInt in listOf(23, 26, 29, 33, 34)) {
            val requested = PermissionsHelper.missingRuntimePermissions(emptyConfig, allMissingSnapshot())
                .toList()
            for (permission in removed) {
                assertFalse("$permission is requested at runtime", permission in requested)
            }
            val items = PermissionGatePolicy.rows(allMissingSnapshot(), sdkInt).map { it.item }
            assertEquals(
                "gate rows must not grow a removed permission on sdk $sdkInt",
                items.size,
                items.distinct().size
            )
            for (item in items) {
                val runtime = PermissionsHelper.runtimePermissionFor(item)
                assertFalse("$item maps back to a removed permission", runtime in removed)
            }
        }
    }

    private fun allMissingSnapshot() = PermissionsSnapshot(
        readSms = false,
        receiveSms = false,
        sendSms = false,
        readPhoneState = false,
        postNotifications = false,
        notificationAccessGranted = false,
        batteryOptimizationIgnored = false,
        autoRevokeWhitelisted = false,
        backgroundUnrestricted = false,
        backgroundDataAllowed = false,
        exactAlarmAllowed = false,
        fullScreenIntentAllowed = false,
        accessibilityCaptureGranted = false
    )
}
