package com.example.sms

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import java.util.Locale

data class OemBackgroundGuide(
    val manufacturerDisplay: String,
    val hasCustomOemScreen: Boolean,
    val instructionArabic: String,
    val restrictedSettingsHintArabic: String = ""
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

    /** True when the device currently has a network advertising internet capability. */
    fun hasActiveInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        return runCatching {
            val active = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    fun isNotificationPolicyGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return true
        return runCatching { nm.isNotificationPolicyAccessGranted }.getOrDefault(false)
    }

    fun isExactAlarmAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return true
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun isFullScreenIntentAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return true
        return runCatching { nm.canUseFullScreenIntent() }.getOrDefault(false)
    }

    fun canDrawOverlays(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
    }

    fun isUsageStatsGranted(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        return runCatching {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    fun canWriteSystemSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return runCatching { Settings.System.canWrite(context) }.getOrDefault(false)
    }

    /** Returns the most recently foregrounded package when Usage Access is granted, or null otherwise. */
    fun resolveRecentForegroundPackage(context: Context, lookbackMs: Long = 120_000L): String? {
        if (!isUsageStatsGranted(context)) return null
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        return runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - lookbackMs, now)
                ?.filter { it.lastTimeUsed > 0L && it.packageName != context.packageName }
                ?.maxByOrNull { it.lastTimeUsed }
                ?.packageName
        }.getOrNull()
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

    fun buildNotificationPolicyAccessIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            PermissionsHelper.buildNotificationListenerSettingsIntent()
        }
    }

    fun buildExactAlarmSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            PermissionsHelper.buildAppDetailsSettingsIntent(context)
        }
    }

    fun buildFullScreenIntentSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            PermissionsHelper.buildAppDetailsSettingsIntent(context)
        }
    }

    fun buildOverlayPermissionIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            PermissionsHelper.buildAppDetailsSettingsIntent(context)
        }
    }

    fun buildUsageAccessSettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                data = Uri.fromParts("package", context.packageName, null)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildWriteSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            PermissionsHelper.buildAppDetailsSettingsIntent(context)
        }
    }

    fun getOemGuide(context: Context): OemBackgroundGuide =
        getOemGuideForManufacturer(Build.MANUFACTURER, resolveOemAutoStartIntent(context) != null)

    /** Pure, JVM-testable lookup for background & restricted-settings steps by manufacturer. */
    fun getOemGuideForManufacturer(manufacturer: String?, hasOemIntent: Boolean): OemBackgroundGuide {
        val brand = (manufacturer ?: "").lowercase(Locale.ROOT)
        return when {
            brand.contains("infinix") || brand.contains("tecno") || brand.contains("itel") || brand.contains("transsion") -> OemBackgroundGuide(
                manufacturerDisplay = "إنفنكس / تكنو / آيتل",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "افتح تطبيق (مدير الهاتف / Phone Master) ← إدارة التطبيقات ← فعّل (التشغيل التلقائي Auto-start)، ومن البطارية اختر (غير مقيد).",
                restrictedSettingsHintArabic = "في إنفنكس (XOS/HiOS): بعد محاولة التفعيل بالخطوة ١، افتح معلومات التطبيق واضغط النقاط الثلاث (⋮) بالأعلى ← «السماح بالإعدادات المقيدة». وإن لم تظهر النقاط، مرّر لأسفل داخل معلومات التطبيق."
            )
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> OemBackgroundGuide(
                manufacturerDisplay = "شاومي / ريدمي / بوكو",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "فعّل (التشغيل التلقائي AutoStart) واختر (بلا قيود No restrictions) " +
                    "في توفير البطارية، وثبّت التطبيق بالقفل في قائمة التطبيقات الأخيرة.",
                restrictedSettingsHintArabic = "في شاومي (HyperOS/MIUI): بعد محاولة التفعيل بالخطوة ١، افتح معلومات التطبيق ومرّر للأسفل (أو اضغط ⋮ بالأعلى) ← «السماح بالإعدادات المقيدة»."
            )
            brand.contains("samsung") -> OemBackgroundGuide(
                manufacturerDisplay = "سامسونج",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "من معلومات التطبيق > البطارية > اختر (غير مقيد Unrestricted) وتأكد من عدم وضع التطبيق في وضع السكون العميق.",
                restrictedSettingsHintArabic = "في سامسونج (One UI): بعد محاولة التفعيل بالخطوة ١، افتح معلومات التطبيق ← زر القائمة (⋮) بالأعلى ← «السماح بالإعدادات المقيدة»."
            )
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") -> OemBackgroundGuide(
                manufacturerDisplay = "أوبو / ريلمي / ون بلس",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "فعّل (السماح بالنشاط في الخلفية) و(التشغيل التلقائي) من إعدادات البطارية الخاصة بالتطبيق.",
                restrictedSettingsHintArabic = "في أوبو/ريلمي/ون بلس (ColorOS): بعد محاولة التفعيل بالخطوة ١، افتح معلومات التطبيق ← زر (⋮) بالأعلى ← «السماح بالإعدادات المقيدة»."
            )
            brand.contains("huawei") || brand.contains("honor") -> OemBackgroundGuide(
                manufacturerDisplay = "هواوي / هونر",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "من إدارة التشغيل (App Launch) أوقف الإدارة التلقائية وفعّل التشغيل التلقائي والتشغيل في الخلفية يدوياً.",
                restrictedSettingsHintArabic = "في هواوي/هونر: افتح معلومات التطبيق ← زر (⋮) بالأعلى ← «السماح بالإعدادات المقيدة» (إن ظهرت)، ثم فعّل التشغيل التلقائي يدوياً."
            )
            brand.contains("vivo") || brand.contains("iqoo") -> OemBackgroundGuide(
                manufacturerDisplay = "فيفو",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "اسمح باستهلاك الطاقة العالي في الخلفية والتشغيل التلقائي من مدير النظام.",
                restrictedSettingsHintArabic = "في فيفو (Funtouch): بعد محاولة التفعيل بالخطوة ١، افتح معلومات التطبيق ← زر (⋮) بالأعلى ← «السماح بالإعدادات المقيدة»."
            )
            else -> OemBackgroundGuide(
                manufacturerDisplay = manufacturer?.ifBlank { "أندرويد" } ?: "أندرويد",
                hasCustomOemScreen = hasOemIntent,
                instructionArabic = "اضبط البطارية على وضع (غير مقيد) وتأكد من عدم تعطيل الصلاحيات تلقائياً عند عدم فتح التطبيق.",
                restrictedSettingsHintArabic = "بعد محاولة التفعيل بالخطوة ١، افتح معلومات التطبيق ← زر القائمة (⋮) بالأعلى ← «السماح بالإعدادات المقيدة»."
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
            // Infinix / Tecno / Itel (Transsion XOS / HiOS)
            ComponentName("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity"),
            ComponentName("com.transsion.phonemanager", "com.itel.autobootmanager.activity.AutoBootMgrActivity"),
            ComponentName("com.cyin.himgr", "com.cyin.himgr.autostart.AutoStartActivity"),
            ComponentName("com.transsion.batterymgr", "com.transsion.batterymgr.ui.BatterySaverActivity"),
            // Xiaomi / Redmi / Poco
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
            // Oppo / Realme / OnePlus
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
            // Vivo / iQOO
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            // Huawei / Honor
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            // Samsung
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
