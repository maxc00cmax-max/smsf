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

data class PermissionsSnapshot(
    val readSms: Boolean,
    val receiveSms: Boolean,
    val sendSms: Boolean,
    val readPhoneState: Boolean,
    val postNotifications: Boolean,
    val notificationAccessGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val autoRevokeWhitelisted: Boolean
) {
    val allSmsCoreGranted: Boolean
        get() = readSms && receiveSms && sendSms

    val allSystemImmunityGranted: Boolean
        get() = allSmsCoreGranted &&
            readPhoneState &&
            postNotifications &&
            notificationAccessGranted &&
            batteryOptimizationIgnored &&
            autoRevokeWhitelisted

    val readinessPercent: Int
        get() {
            val checks = listOf(
                readSms,
                receiveSms,
                sendSms,
                readPhoneState,
                postNotifications,
                notificationAccessGranted,
                batteryOptimizationIgnored,
                autoRevokeWhitelisted
            )
            return (checks.count { it } * 100) / checks.size
        }
}

object PermissionsHelper {

    fun hasSmsReadPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasPhoneStatePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    fun getSnapshot(context: Context): PermissionsSnapshot {
        val readSms = hasSmsReadPermission(context)
        val receiveSms = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        val sendSms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        val readPhone = hasPhoneStatePermission(context)
        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val notifAccess = InstalledAppsHelper.isNotificationListenerEnabled(context)
        val batteryIgnored = BackgroundImmunityHelper.isIgnoringBatteryOptimizations(context)
        val autoRevokeOk = BackgroundImmunityHelper.isAutoRevokeWhitelisted(context)

        return PermissionsSnapshot(
            readSms = readSms,
            receiveSms = receiveSms,
            sendSms = sendSms,
            readPhoneState = readPhone,
            postNotifications = notifications,
            notificationAccessGranted = notifAccess,
            batteryOptimizationIgnored = batteryIgnored,
            autoRevokeWhitelisted = autoRevokeOk
        )
    }

    fun requiredRuntimePermissions(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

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

    /** The runtime permission a gate row asks for, or null when the row opens a settings screen. */
    fun runtimePermissionFor(item: GateItem): String? = when (item) {
        GateItem.RECEIVE_SMS -> Manifest.permission.RECEIVE_SMS
        GateItem.READ_SMS -> Manifest.permission.READ_SMS
        GateItem.SEND_SMS -> Manifest.permission.SEND_SMS
        GateItem.PHONE_STATE -> Manifest.permission.READ_PHONE_STATE
        GateItem.POST_NOTIFICATIONS ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.POST_NOTIFICATIONS
            } else {
                null
            }
        GateItem.NOTIFICATION_ACCESS, GateItem.BATTERY_EXEMPT -> null
    }

    /** Where a row takes her when it is not a runtime permission. */
    fun settingsIntentFor(context: Context, item: GateItem): Intent? = when (item) {
        GateItem.NOTIFICATION_ACCESS -> buildNotificationListenerDetailIntent(context)
        GateItem.BATTERY_EXEMPT -> buildBatteryOptimizationIntent(context)
        else -> null
    }
}
