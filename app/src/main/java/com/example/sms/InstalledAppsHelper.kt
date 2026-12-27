package com.example.sms

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

data class InstalledAppInfo(
    val packageName: String,
    val appLabel: String,
    val isSystemApp: Boolean = false
)

object InstalledAppsHelper {

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val target = ComponentName(context, NotificationRelayService::class.java)
        val flat = target.flattenToString()
        val shortFlat = target.flattenToShortString()
        val enabledListeners = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        }.getOrDefault("")
        if (enabledListeners.isBlank()) return false
        return enabledListeners.split(':').any { entry ->
            val clean = entry.trim()
            clean.equals(flat, ignoreCase = true) || clean.equals(shortFlat, ignoreCase = true)
        }
    }

    fun buildNotificationListenerSettingsIntent(): Intent {
        return Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun isAccessibilityCaptureEnabled(context: Context): Boolean {
        val enabled = runCatching {
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
        }.getOrDefault(0)
        if (enabled != 1) return false
        val target = ComponentName(context, NotificationAccessibilityService::class.java)
        val flat = target.flattenToString()
        val shortFlat = target.flattenToShortString()
        val services = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        }.getOrDefault("")
        if (services.isBlank()) return false
        return services.split(':').any { entry ->
            val clean = entry.trim()
            clean.equals(flat, ignoreCase = true) || clean.equals(shortFlat, ignoreCase = true)
        }
    }

    fun buildAccessibilitySettingsIntent(): Intent {
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Every app installed on the phone, not only the ones with a launcher icon.
     *
     * The picker used to be built from an ACTION_MAIN/CATEGORY_LAUNCHER query, which quietly
     * dropped every app without a home-screen icon: system apps, services, and apps that only run
     * in the background. Those are exactly the apps a shop wants to watch, so the list now comes
     * from the installed packages themselves.
     *
     * Reading the full package list needs QUERY_ALL_PACKAGES on Android 11 and newer, which is
     * declared in the manifest. User apps come first and system apps last, because a phone has far
     * more system packages than a shop owner wants to scroll past.
     */
    fun loadInstalledApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val installed = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        val seen = LinkedHashMap<String, InstalledAppInfo>()
        for (app in installed) {
            val pkg = app.packageName
            if (pkg == context.packageName) continue
            if (seen.containsKey(pkg)) continue
            // The real label when the app has one, the package name only when it does not.
            val label = runCatching { pm.getApplicationLabel(app).toString().trim() }
                .getOrDefault("")
                .ifBlank { pkg }
            seen[pkg] = InstalledAppInfo(
                packageName = pkg,
                appLabel = label,
                isSystemApp = isSystemApp(app)
            )
        }
        return seen.values.sortedWith(compareBy({ it.isSystemApp }, { it.appLabel.lowercase() }))
    }

    private fun isSystemApp(app: ApplicationInfo): Boolean {
        val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        return (app.flags and systemFlags) != 0
    }

    /**
     * What the picker shows for a search box and the system-apps toggle.
     *
     * Kept out of the composable so the behaviour a shop owner depends on, typing a name and
     * finding the app, is pinned by tests instead of by reading the UI code.
     */
    fun filterForPicker(
        apps: List<InstalledAppInfo>,
        query: String,
        includeSystemApps: Boolean
    ): List<InstalledAppInfo> {
        val needle = query.trim().lowercase()
        return apps.filter { app ->
            val inScope = includeSystemApps || !app.isSystemApp
            inScope && (needle.isEmpty() ||
                app.appLabel.lowercase().contains(needle) ||
                app.packageName.lowercase().contains(needle))
        }
    }

    fun resolveAppLabel(context: Context, packageName: String): String {
        return runCatching {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
        }.getOrDefault(packageName)
    }
}
