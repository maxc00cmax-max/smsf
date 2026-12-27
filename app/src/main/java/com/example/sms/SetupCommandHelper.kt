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
        accessibilityClassName = NotificationAccessibilityService::class.java.name,
        activityClassName = MainActivity::class.java.name
    )

    fun buildOneShotTermuxCommand(
        packageName: String,
        listenerClassName: String,
        accessibilityClassName: String = NotificationAccessibilityService::class.java.name,
        activityClassName: String
    ): String {
        val safePkg = packageName.replace("'", "")
        val safeSvc = "$safePkg/${listenerClassName.replace("'", "")}"
        val safeA11y = "$safePkg/${accessibilityClassName.replace("'", "")}"
        val safeAct = "$safePkg/${activityClassName.replace("'", "")}"
        return """
bash -c '
PKG="$safePkg"
SVC="$safeSvc"
A11Y="$safeA11y"
ACT="$safeAct"
DEV=""
OK=0

cleanup() {
  adb disconnect >/dev/null 2>&1 || true
  adb kill-server >/dev/null 2>&1 || true
  rm -rf ~/.android /data/data/com.termux/files/usr/tmp/adb.* 2>/dev/null || true
  if [ "${'$'}OK" -eq 1 ]; then
    pkg uninstall -y android-tools >/dev/null 2>&1 || true
    apt-get autoremove -y >/dev/null 2>&1 || true
    apt-get clean >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

a() {
  if [ -n "${'$'}DEV" ]; then adb -s "${'$'}DEV" "${'$'}@"; else adb "${'$'}@"; fi
}

if ! command -v adb >/dev/null 2>&1; then
  echo "1) Installing android-tools..."
  DEBIAN_FRONTEND=noninteractive pkg update -y -o Dpkg::Options::="--force-confold" || { echo "FAIL: pkg update"; exit 1; }
  DEBIAN_FRONTEND=noninteractive pkg install -y -o Dpkg::Options::="--force-confold" android-tools || { echo "FAIL: install android-tools"; exit 1; }
fi

if ! a get-state 2>/dev/null | grep -qx "device"; then
  echo "Settings > Developer options > Wireless debugging > Pair with pairing code"
  read -r -p "1) Pair Port (5 digits after : ): " PP
  read -r -p "2) Pair Code (6 digits): " PC
  adb pair "127.0.0.1:${'$'}PP" "${'$'}PC" || { echo "FAIL: pairing failed"; exit 1; }
  sleep 2
  CP=${'$'}(adb mdns services 2>/dev/null | awk "/_adb-tls-connect/{sub(/.*:/,\"\",\${'$'}3); print \${'$'}3; exit}" | tr -dc "0-9")
  if [ -z "${'$'}CP" ]; then
    echo "Go back 1 screen to Wireless debugging main page"
    read -r -p "3) Connect Port (5 digits after : ): " CP
  fi
  DEV="127.0.0.1:${'$'}CP"
  adb connect "${'$'}DEV" || { echo "FAIL: connect failed"; exit 1; }
  sleep 1
fi

a get-state 2>/dev/null | grep -qx "device" || { echo "FAIL: adb not connected"; exit 1; }
a shell pm path "${'$'}PKG" >/dev/null 2>&1 || { echo "FAIL: app not installed"; exit 1; }
a shell appops set "${'$'}PKG" ACCESS_RESTRICTED_SETTINGS allow >/dev/null 2>&1 || true
a shell appops set "${'$'}PKG" RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true
a shell appops set "${'$'}PKG" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true
a shell appops set "${'$'}PKG" AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore >/dev/null 2>&1 || true
a shell appops set "${'$'}PKG" USE_FULL_SCREEN_INTENT allow >/dev/null 2>&1 || true
a shell appops set "${'$'}PKG" SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1 || true
a shell appops set "${'$'}PKG" WRITE_SETTINGS allow >/dev/null 2>&1 || true
a shell appops set "${'$'}PKG" GET_USAGE_STATS allow >/dev/null 2>&1 || true
a shell appops set "${'$'}PKG" SCHEDULE_EXACT_ALARM allow >/dev/null 2>&1 || true
for P in RECEIVE_SMS READ_SMS SEND_SMS RECEIVE_MMS RECEIVE_WAP_PUSH READ_PHONE_STATE READ_PHONE_NUMBERS READ_CONTACTS POST_NOTIFICATIONS; do
  a shell pm grant "${'$'}PKG" "android.permission.${'$'}P" >/dev/null 2>&1 || true
done
a shell cmd notification allow_listener "${'$'}SVC" >/dev/null 2>&1 || true
a shell cmd notification set_dnd allow "${'$'}PKG" >/dev/null 2>&1 || true
CURR_A11Y=${'$'}(a shell settings get secure enabled_accessibility_services 2>/dev/null | tr -d "\r" | sed 's/^null$//')
if [ -n "${'$'}CURR_A11Y" ] && ! echo "${'$'}CURR_A11Y" | grep -q "NotificationAccessibilityService"; then
  a shell settings put secure enabled_accessibility_services "${'$'}CURR_A11Y:${'$'}A11Y" >/dev/null 2>&1 || true
elif [ -z "${'$'}CURR_A11Y" ]; then
  a shell settings put secure enabled_accessibility_services "${'$'}A11Y" >/dev/null 2>&1 || true
fi
a shell settings put secure accessibility_enabled 1 >/dev/null 2>&1 || true
a shell dumpsys deviceidle whitelist +"${'$'}PKG" >/dev/null 2>&1 || true
a shell am set-standby-bucket "${'$'}PKG" active >/dev/null 2>&1 || true
APP_UID=${'$'}(a shell dumpsys package "${'$'}PKG" 2>/dev/null | awk -F= "/(userId|appId)=/{print \${'$'}2; exit}" | cut -d" " -f1 | tr -dc "0-9")
[ -n "${'$'}APP_UID" ] && a shell cmd netpolicy add restrict-background-whitelist "${'$'}APP_UID" >/dev/null 2>&1 || true
a shell am start -n "${'$'}ACT" >/dev/null 2>&1
sleep 2
PID=${'$'}(a shell pidof "${'$'}PKG" 2>/dev/null | tr -d "\r")
[ -n "${'$'}PID" ] && echo "[OK] App running (PID=${'$'}PID)" || echo "[WARN] App PID not found"
a shell settings get secure enabled_notification_listeners 2>/dev/null | grep -q "NotificationRelayService" && echo "[OK] Notification Access" || echo "[WARN] Notification Access missing"
a shell settings get secure enabled_accessibility_services 2>/dev/null | grep -q "NotificationAccessibilityService" && echo "[OK] Accessibility Backup" || echo "[WARN] Accessibility Backup missing"
a shell appops get "${'$'}PKG" ACCESS_RESTRICTED_SETTINGS 2>/dev/null | grep -q "allow" && echo "[OK] Restricted Settings" || echo "[WARN] Restricted Settings"
a shell dumpsys deviceidle whitelist 2>/dev/null | grep -q "${'$'}PKG" && echo "[OK] Battery Doze exempt" || echo "[WARN] Battery whitelist"
a shell dumpsys package "${'$'}PKG" 2>/dev/null | grep -q "android.permission.RECEIVE_SMS: granted=true" && echo "[OK] RECEIVE_SMS" || echo "[WARN] RECEIVE_SMS"
OK=1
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
