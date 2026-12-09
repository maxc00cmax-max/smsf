package com.example.sms

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

data class InstalledAppInfo(
    val packageName: String,
    val appLabel: String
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

    fun loadLaunchableApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrDefault(emptyList())

        val seen = LinkedHashMap<String, InstalledAppInfo>()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            if (!seen.containsKey(pkg)) {
                val label = runCatching { info.loadLabel(pm).toString().trim() }
                    .getOrDefault(pkg)
                    .ifBlank { pkg }
                seen[pkg] = InstalledAppInfo(packageName = pkg, appLabel = label)
            }
        }
        return seen.values.sortedBy { it.appLabel.lowercase() }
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
