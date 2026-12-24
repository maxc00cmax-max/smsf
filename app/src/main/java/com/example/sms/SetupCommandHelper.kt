package com.example.sms

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.example.MainActivity
import java.io.File

/**
 * Safe local cache cleanup and one-shot Termux/ADB setup command builder.
 *
 * Android forbids normal apps from silently granting themselves runtime permissions, Notification
 * Access, or ACCESS_RESTRICTED_SETTINGS. This helper keeps the app honest: it offers safe local
 * cache cleanup (never touching Room DB, vault, or forwarding settings) and copies a self-cleaning
 * Termux/ADB command for technicians when remote setup is used.
 */
object SetupCommandHelper {

    fun clearTemporaryCache(context: Context): Long {
        var freedBytes = 0L
        freedBytes += deleteChildrenSafely(context.cacheDir)
        context.externalCacheDir?.let { freedBytes += deleteChildrenSafely(it) }
        return freedBytes
    }

    private fun deleteChildrenSafely(dir: File?): Long {
        if (dir == null || !dir.exists() || !dir.isDirectory) return 0L
        var freed = 0L
        val children = dir.listFiles() ?: return 0L
        for (child in children) {
            freed += deleteTreeSafely(child)
        }
        return freed
    }

    private fun deleteTreeSafely(file: File): Long {
        var freed = 0L
        if (file.isDirectory) {
            file.listFiles()?.forEach { child ->
                freed += deleteTreeSafely(child)
            }
        }
        val size = if (file.isFile) runCatching { file.length() }.getOrDefault(0L) else 0L
        if (runCatching { file.delete() }.getOrDefault(false)) {
            freed += size
        }
        return freed
    }

    fun formatFreedBytesArabic(bytes: Long): String = when {
        bytes <= 0L -> "الملفات المؤقتة نظيفة بالفعل (0 بايت)."
        bytes < 1024L -> "تم تنظيف $bytes بايت من الملفات المؤقتة."
        bytes < 1024L * 1024L -> "تم تنظيف ${bytes / 1024L} كيلوبايت من الملفات المؤقتة."
        else -> {
            val mb = (bytes / (1024.0 * 1024.0))
            "تم تنظيف ${"%.1f".format(java.util.Locale.US, mb)} ميجابايت من الملفات المؤقتة."
        }
    }

    fun buildForContext(context: Context): String = buildOneShotTermuxCommand(
        packageName = context.packageName,
        listenerClassName = NotificationRelayService::class.java.name,
        activityClassName = MainActivity::class.java.name
    )

    fun buildOneShotTermuxCommand(
        packageName: String,
        listenerClassName: String,
        activityClassName: String
    ): String {
        val safePkg = packageName.replace("'", "")
        val safeSvc = "$safePkg/${listenerClassName.replace("'", "")}"
        val safeAct = "$safePkg/${activityClassName.replace("'", "")}"
        return """
bash -c '
PKG="$safePkg"
SVC="$safeSvc"
ACT="$safeAct"
echo "1) Installing tools..."
pkg update -y >/dev/null 2>&1 && pkg install -y android-tools >/dev/null 2>&1
if ! adb get-state 2>/dev/null | grep -qx "device"; then
  echo "--- خيارات المطور > تصحيح الأخطاء اللاسلكي > إقران برمز ---"
  read -r -p "Pair Port: " PP
  read -r -p "Pair Code: " PC
  adb pair "127.0.0.1:${'$'}PP" "${'$'}PC" || { echo "FAIL: pairing failed"; exit 1; }
  read -r -p "Connect Port: " CP
  adb connect "127.0.0.1:${'$'}CP" || true
  sleep 1
fi
adb get-state 2>/dev/null | grep -qx "device" || { echo "FAIL: adb not connected"; exit 1; }
adb shell pm path "${'$'}PKG" >/dev/null 2>&1 || { echo "FAIL: app not installed"; exit 1; }
adb shell appops set "${'$'}PKG" ACCESS_RESTRICTED_SETTINGS allow
adb shell appops set "${'$'}PKG" RUN_ANY_IN_BACKGROUND allow
adb shell appops set "${'$'}PKG" AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore
for P in RECEIVE_SMS READ_SMS SEND_SMS READ_PHONE_STATE POST_NOTIFICATIONS; do
  adb shell pm grant "${'$'}PKG" "android.permission.${'$'}P" >/dev/null 2>&1 || true
done
adb shell cmd notification allow_listener "${'$'}SVC" >/dev/null 2>&1 || true
adb shell dumpsys deviceidle whitelist +"${'$'}PKG" >/dev/null 2>&1 || true
adb shell am set-standby-bucket "${'$'}PKG" active >/dev/null 2>&1 || true
APP_UID=${'$'}(adb shell dumpsys package "${'$'}PKG" 2>/dev/null | awk -F= "/(userId|appId)=/{print \${'$'}2; exit}" | cut -d" " -f1 | tr -dc "0-9")
[ -n "${'$'}APP_UID" ] && adb shell cmd netpolicy add restrict-background-whitelist "${'$'}APP_UID" >/dev/null 2>&1 || true
adb shell am start -n "${'$'}ACT" >/dev/null 2>&1
sleep 2
PID=${'$'}(adb shell pidof "${'$'}PKG" 2>/dev/null | tr -d "\r")
[ -n "${'$'}PID" ] && echo "[OK] App running (PID=${'$'}PID)" || echo "[WARN] App PID not found"
adb shell settings get secure enabled_notification_listeners 2>/dev/null | grep -q "NotificationRelayService" && echo "[OK] Notification Access" || echo "[WARN] Notification Access missing"
adb shell appops get "${'$'}PKG" ACCESS_RESTRICTED_SETTINGS 2>/dev/null | grep -q "allow" && echo "[OK] Restricted Settings" || echo "[WARN] Restricted Settings"
adb shell dumpsys deviceidle whitelist 2>/dev/null | grep -q "${'$'}PKG" && echo "[OK] Battery Doze exempt" || echo "[WARN] Battery whitelist"
adb shell dumpsys package "${'$'}PKG" 2>/dev/null | grep -q "android.permission.RECEIVE_SMS: granted=true" && echo "[OK] RECEIVE_SMS" || echo "[WARN] RECEIVE_SMS"
adb disconnect >/dev/null 2>&1 || true
adb kill-server >/dev/null 2>&1 || true
rm -rf ~/.android /data/data/com.termux/files/usr/tmp/adb.* 2>/dev/null || true
pkg uninstall -y android-tools >/dev/null 2>&1 || true
apt-get autoremove -y >/dev/null 2>&1 || true
apt-get clean >/dev/null 2>&1 || true
echo "DONE. Turn OFF Wireless Debugging in Settings."
'
        """.trimIndent()
    }

    fun copyCommandToClipboard(context: Context): Boolean {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        return runCatching {
            val clip = ClipData.newPlainText("hisn_setup_command", buildForContext(context))
            clipboard.setPrimaryClip(clip)
            true
        }.getOrDefault(false)
    }
}
