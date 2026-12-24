package com.example.sms

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale

data class OemBackgroundGuide(
    val manufacturerDisplay: String,
    val hasCustomOemScreen: Boolean,
    val instructionArabic: String
)

object BackgroundImmunityHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerMgr = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching {
            powerMgr.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
    }

    fun isAutoRevokeWhitelisted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        return runCatching {
            context.packageManager.isAutoRevokeWhitelisted
        }.getOrDefault(true)
    }

    /** True unless Android 9+ explicitly placed the app in "Restricted" background mode. */
    fun isBackgroundUnrestricted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return true
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        return runCatching {
            !am.isBackgroundRestricted
        }.getOrDefault(true)
    }

    /** True unless Data Saver is enabled and blocking this app's background network traffic. */
    fun isBackgroundDataAllowed(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        return runCatching {
            cm.restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }.getOrDefault(true)
    }

    fun buildBatteryOptimizationRequestIntent(context: Context): Intent {
        return Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildBatteryOptimizationListIntent(): Intent {
        return Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildAutoRevokeWhitelistIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Intent.ACTION_AUTO_REVOKE_PERMISSIONS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            PermissionsHelper.buildAppDetailsSettingsIntent(context)
        }
    }

    fun buildBackgroundDataWhitelistIntent(context: Context): Intent {
        return Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun getOemGuide(context: Context): OemBackgroundGuide {
        val brand = (Build.MANUFACTURER ?: "").lowercase(Locale.ROOT)
        val hasOemIntent = resolveOemAutoStartIntent(context) != null
        return when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> OemBackgroundGuide(
                manufacturerDisplay = "شاومي / ريدمي / بوكو",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "فعّل (التشغيل التلقائي AutoStart) واختر (بلا قيود No restrictions) " +
                    "في توفير البطارية، وثبّت التطبيق بالقفل في قائمة التطبيقات الأخيرة."
            )
            brand.contains("samsung") -> OemBackgroundGuide(
                manufacturerDisplay = "سامسونج",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "من معلومات التطبيق > البطارية > اختر (غير مقيد Unrestricted) وتأكد من عدم وضع التطبيق في وضع السكون العميق."
            )
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") -> OemBackgroundGuide(
                manufacturerDisplay = "أوبو / ريلمي / ون بلس",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "فعّل (السماح بالنشاط في الخلفية) و(التشغيل التلقائي) من إعدادات البطارية الخاصة بالتطبيق."
            )
            brand.contains("huawei") || brand.contains("honor") -> OemBackgroundGuide(
                manufacturerDisplay = "هواوي / هونر",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "من إدارة التشغيل (App Launch) أوقف الإدارة التلقائية وفعّل التشغيل التلقائي والتشغيل في الخلفية يدوياً."
            )
            brand.contains("vivo") || brand.contains("iqoo") -> OemBackgroundGuide(
                manufacturerDisplay = "فيفو",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "اسمح باستهلاك الطاقة العالي في الخلفية والتشغيل التلقائي من مدير النظام."
            )
            else -> OemBackgroundGuide(
                manufacturerDisplay = Build.MANUFACTURER?.ifBlank { "أندرويد" } ?: "أندرويد",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "اضبط البطارية على وضع (غير مقيد) وتأكد من عدم تعطيل الصلاحيات تلقائياً عند عدم فتح التطبيق."
            )
        }
    }

    fun openOemBackgroundSettings(context: Context): Boolean {
        val intent = resolveOemAutoStartIntent(context)
            ?: PermissionsHelper.buildAppDetailsSettingsIntent(context)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun resolveOemAutoStartIntent(context: Context): Intent? {
        val pm = context.packageManager
        val candidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
            ComponentName("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity")
        )
        for (cn in candidates) {
            val intent = Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (pm.resolveActivity(intent, 0) != null) {
                return intent
            }
        }
        return null
    }
}
