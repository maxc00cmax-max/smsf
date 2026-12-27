package com.example.sms

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.data.ForwardingConfig

data class PermissionsSnapshot(
    val readSms: Boolean,
    val receiveSms: Boolean,
    val sendSms: Boolean,
    val readPhoneState: Boolean,
    val postNotifications: Boolean,
    val notificationAccessGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val autoRevokeWhitelisted: Boolean,
    val backgroundUnrestricted: Boolean = true,
    val backgroundDataAllowed: Boolean = true,
    val readContacts: Boolean = true,
    val readPhoneNumbers: Boolean = true,
    val receiveMms: Boolean = true,
    val notificationPolicyGranted: Boolean = true,
    val exactAlarmAllowed: Boolean = true,
    val fullScreenIntentAllowed: Boolean = true,
    val overlayAllowed: Boolean = true,
    val accessibilityCaptureGranted: Boolean = true,
    val usageStatsGranted: Boolean = true,
    val writeSettingsGranted: Boolean = true
) {
    val allSmsCoreGranted: Boolean
        get() = readSms && receiveSms && sendSms

    val allSystemImmunityGranted: Boolean
        get() = allSmsCoreGranted &&
            readPhoneState &&
            readPhoneNumbers &&
            readContacts &&
            receiveMms &&
            postNotifications &&
            notificationAccessGranted &&
            accessibilityCaptureGranted &&
            notificationPolicyGranted &&
            batteryOptimizationIgnored &&
            autoRevokeWhitelisted &&
            backgroundUnrestricted &&
            backgroundDataAllowed &&
            usageStatsGranted &&
            writeSettingsGranted &&
            exactAlarmAllowed &&
            fullScreenIntentAllowed &&
            overlayAllowed

    val readinessPercent: Int
        get() {
            val checks = listOf(
                readSms,
                receiveSms,
                sendSms,
                receiveMms,
                readPhoneState,
                readPhoneNumbers,
                readContacts,
                postNotifications,
                notificationAccessGranted,
                accessibilityCaptureGranted,
                notificationPolicyGranted,
                batteryOptimizationIgnored,
                autoRevokeWhitelisted,
                backgroundUnrestricted,
                backgroundDataAllowed,
                usageStatsGranted,
                writeSettingsGranted,
                exactAlarmAllowed,
                fullScreenIntentAllowed,
                overlayAllowed
            )
            return (checks.count { it } * 100) / checks.size
        }
}

object PermissionsHelper {

    fun hasSmsReadPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasPhoneStatePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun getSnapshot(context: Context): PermissionsSnapshot {
        val readSms = hasSmsReadPermission(context)
        val receiveSms = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        val sendSms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        val receiveMms = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_MMS) == PackageManager.PERMISSION_GRANTED
        val readPhone = hasPhoneStatePermission(context)
        val readPhoneNumbers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_NUMBERS) == PackageManager.PERMISSION_GRANTED
        } else {
            readPhone
        }
        val readContacts = hasContactsPermission(context)
        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val notifAccess = InstalledAppsHelper.isNotificationListenerEnabled(context)
        val accessibilityGranted = InstalledAppsHelper.isAccessibilityCaptureEnabled(context)
        val notifPolicy = BackgroundImmunityHelper.isNotificationPolicyGranted(context)
        val batteryIgnored = BackgroundImmunityHelper.isIgnoringBatteryOptimizations(context)
        val autoRevokeOk = BackgroundImmunityHelper.isAutoRevokeWhitelisted(context)
        val backgroundUnrestricted = BackgroundImmunityHelper.isBackgroundUnrestricted(context)
        val backgroundDataAllowed = BackgroundImmunityHelper.isBackgroundDataAllowed(context)
        val usageStatsGranted = BackgroundImmunityHelper.isUsageStatsGranted(context)
        val writeSettingsGranted = BackgroundImmunityHelper.canWriteSystemSettings(context)
        val exactAlarmAllowed = BackgroundImmunityHelper.isExactAlarmAllowed(context)
        val fullScreenAllowed = BackgroundImmunityHelper.isFullScreenIntentAllowed(context)
        val overlayAllowed = BackgroundImmunityHelper.canDrawOverlays(context)

        return PermissionsSnapshot(
            readSms = readSms,
            receiveSms = receiveSms,
            sendSms = sendSms,
            readPhoneState = readPhone,
            postNotifications = notifications,
            notificationAccessGranted = notifAccess,
            batteryOptimizationIgnored = batteryIgnored,
            autoRevokeWhitelisted = autoRevokeOk,
            backgroundUnrestricted = backgroundUnrestricted,
            backgroundDataAllowed = backgroundDataAllowed,
            readContacts = readContacts,
            readPhoneNumbers = readPhoneNumbers,
            receiveMms = receiveMms,
            notificationPolicyGranted = notifPolicy,
            exactAlarmAllowed = exactAlarmAllowed,
            fullScreenIntentAllowed = fullScreenAllowed,
            overlayAllowed = overlayAllowed,
            accessibilityCaptureGranted = accessibilityGranted,
            usageStatsGranted = usageStatsGranted,
            writeSettingsGranted = writeSettingsGranted
        )
    }

    /**
     * Requests every missing runtime permission aggressively upfront (important or auxiliary) so
     * SMS capture, SIM detection, MMS/WAP push, contacts sender lookup, and notification alerts
     * all run with maximum capability from first setup.
     */
    @Suppress("UNUSED_PARAMETER")
    fun missingRuntimePermissions(config: ForwardingConfig, permissions: PermissionsSnapshot): Array<String> =
        buildList {
            if (!permissions.receiveSms) add(Manifest.permission.RECEIVE_SMS)
            if (!permissions.readSms) add(Manifest.permission.READ_SMS)
            if (!permissions.sendSms) add(Manifest.permission.SEND_SMS)
            if (!permissions.receiveMms) {
                add(Manifest.permission.RECEIVE_MMS)
                add(Manifest.permission.RECEIVE_WAP_PUSH)
            }
            if (!permissions.readPhoneState) add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !permissions.readPhoneNumbers) {
                add(Manifest.permission.READ_PHONE_NUMBERS)
            }
            if (!permissions.readContacts) add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !permissions.postNotifications) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

    fun buildAppDetailsSettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildNotificationListenerSettingsIntent(): Intent =
        InstalledAppsHelper.buildNotificationListenerSettingsIntent()

    /**
     * The exact screen for this app's listener, not the list of every listener on the phone.
     * That per-app screen only exists from Android 11; before it, the list is the closest thing.
     */
    fun buildNotificationListenerDetailIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val component = ComponentName(context, NotificationRelayService::class.java)
            return Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    component.flattenToString()
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return buildNotificationListenerSettingsIntent()
    }

    fun buildBatteryOptimizationIntent(context: Context): Intent =
        BackgroundImmunityHelper.buildBatteryOptimizationRequestIntent(context)

    fun buildDateSettingsIntent(): Intent =
        Intent(Settings.ACTION_DATE_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * Launches a settings screen safely, falling back to the notification listener list or battery
     * list (when applicable) and then App Info so a button never becomes a dead tap on OEM ROMs
     * such as Infinix/XOS or Xiaomi that omit a direct detail settings page.
     */
    fun openSettingsWithFallback(
        context: Context,
        primary: Intent,
        batteryFallback: Boolean = false,
        notificationListFallback: Boolean = false
    ): Boolean {
        if (runCatching { context.startActivity(primary); true }.getOrDefault(false)) return true
        if (notificationListFallback) {
            if (runCatching {
                    context.startActivity(buildNotificationListenerSettingsIntent())
                    true
                }.getOrDefault(false)
            ) return true
        }
        if (batteryFallback) {
            if (runCatching {
                    context.startActivity(BackgroundImmunityHelper.buildBatteryOptimizationListIntent())
                    true
                }.getOrDefault(false)
            ) return true
        }
        return runCatching {
            context.startActivity(buildAppDetailsSettingsIntent(context))
            true
        }.getOrDefault(false)
    }

    /** The runtime permission a gate row asks for, or null when the row opens a settings screen. */
    fun runtimePermissionFor(item: GateItem): String? = when (item) {
        GateItem.RECEIVE_SMS -> Manifest.permission.RECEIVE_SMS
        GateItem.READ_SMS -> Manifest.permission.READ_SMS
        GateItem.SEND_SMS -> Manifest.permission.SEND_SMS
        GateItem.RECEIVE_MMS -> Manifest.permission.RECEIVE_MMS
        GateItem.PHONE_STATE -> Manifest.permission.READ_PHONE_STATE
        GateItem.READ_PHONE_NUMBERS ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Manifest.permission.READ_PHONE_NUMBERS
            } else {
                null
            }
        GateItem.READ_CONTACTS -> Manifest.permission.READ_CONTACTS
        GateItem.POST_NOTIFICATIONS ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.POST_NOTIFICATIONS
            } else {
                null
            }
        GateItem.NOTIFICATION_ACCESS,
        GateItem.ACCESSIBILITY_CAPTURE,
        GateItem.NOTIFICATION_POLICY,
        GateItem.BATTERY_EXEMPT,
        GateItem.BACKGROUND_UNRESTRICTED,
        GateItem.BACKGROUND_DATA,
        GateItem.AUTO_REVOKE_EXEMPT,
        GateItem.USAGE_STATS,
        GateItem.WRITE_SETTINGS,
        GateItem.EXACT_ALARM,
        GateItem.FULL_SCREEN_INTENT,
        GateItem.SYSTEM_ALERT_WINDOW -> null
    }

    /** Where a row takes her when it is not a runtime permission. */
    fun settingsIntentFor(context: Context, item: GateItem): Intent? = when (item) {
        GateItem.NOTIFICATION_ACCESS -> buildNotificationListenerDetailIntent(context)
        GateItem.ACCESSIBILITY_CAPTURE -> InstalledAppsHelper.buildAccessibilitySettingsIntent()
        GateItem.NOTIFICATION_POLICY -> BackgroundImmunityHelper.buildNotificationPolicyAccessIntent()
        GateItem.BATTERY_EXEMPT -> buildBatteryOptimizationIntent(context)
        GateItem.BACKGROUND_UNRESTRICTED -> buildAppDetailsSettingsIntent(context)
        GateItem.BACKGROUND_DATA -> BackgroundImmunityHelper.buildBackgroundDataWhitelistIntent(context)
        GateItem.AUTO_REVOKE_EXEMPT -> BackgroundImmunityHelper.buildAutoRevokeWhitelistIntent(context)
        GateItem.USAGE_STATS -> BackgroundImmunityHelper.buildUsageAccessSettingsIntent(context)
        GateItem.WRITE_SETTINGS -> BackgroundImmunityHelper.buildWriteSettingsIntent(context)
        GateItem.EXACT_ALARM -> BackgroundImmunityHelper.buildExactAlarmSettingsIntent(context)
        GateItem.FULL_SCREEN_INTENT -> BackgroundImmunityHelper.buildFullScreenIntentSettingsIntent(context)
        GateItem.SYSTEM_ALERT_WINDOW -> BackgroundImmunityHelper.buildOverlayPermissionIntent(context)
        else -> null
    }
}
