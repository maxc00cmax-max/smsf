#!/usr/bin/env bash
# Drives the exact signed APK with adb, on an emulator, so the proof is of the file she will
# install rather than of a debug build. No credential is used anywhere in here: the login step types
# a deliberately wrong token and expects the live server's own refusal on screen, which proves the
# artifact reaches her backend and shows what the server said.
#
# What would have to break for this to fail: the signed APK not installing, the app not opening, the
# dashboard not offering the admin card on the ungated build, the login screen not counting the baked
# address as saved, or the backend not being reached at all.
set -uo pipefail

# The emulator runner executes each line of the workflow script in its own shell, so nothing set on
# one line survives to the next. With no argument, find the downloaded artifact here instead.
if [ "$#" -ge 1 ] && [ -n "$1" ]; then
  APK="$1"
else
  APK=$(find artifact -name '*.apk' | head -n1)
fi
[ -n "${APK:-}" ] || { echo "FAIL: no APK under artifact/" >&2; exit 1; }
PKG="com.aistudio.hisnsms.v8k4m2"
OUT="proof-screens"
SERVER_REFUSAL="كلمة مرور الأدمن غير صحيحة"
ADMIN_CARD="افتح لوحة الأدمن"
SERVER_SAVED="رابط السيرفر محفوظ"

mkdir -p "$OUT"

fail() {
  echo "FAIL: $*" >&2
  adb logcat -d -t 200 > "$OUT/logcat.txt" 2>/dev/null || true
  exit 1
}

shot() {
  adb exec-out screencap -p > "$OUT/$1.png"
  local bytes
  bytes=$(stat -c%s "$OUT/$1.png")
  # A screenshot that is not a PNG is error text with a .png name, and a green job that proves
  # nothing. Assert the signature and a floor on the size.
  [ "$(head -c8 "$OUT/$1.png" | od -An -tx1 | tr -d ' \n')" = "89504e470d0a1a0a" ] || fail "$1 is not a PNG"
  [ "$bytes" -gt 20000 ] || fail "$1 is only $bytes bytes"
  echo "shot $1 ($bytes bytes)"
}

dump_ui() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > /tmp/ui.xml 2>/dev/null
}

has_text() { grep -q -F -- "$1" /tmp/ui.xml; }

tap_text() {
  local needle="$1" coords
  dump_ui
  coords=$(python3 - "$needle" <<'PY'
import re, sys, xml.etree.ElementTree as ET
needle = sys.argv[1]
try:
    tree = ET.parse('/tmp/ui.xml')
except Exception:
    sys.exit(0)
for node in tree.iter('node'):
    label = (node.get('text') or '') + ' ' + (node.get('content-desc') or '')
    if needle in label:
        m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds') or '')
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
PY
)
  [ -n "${coords:-}" ] || fail "could not find '$needle' on screen"
  # shellcheck disable=SC2086
  adb shell input tap $coords
  sleep 1
}

adb wait-for-device
echo "installing $APK"
adb install -r "$APK" > "$OUT/install.txt" 2>&1 || { cat "$OUT/install.txt"; fail "the signed APK did not install"; }
grep -q "Success" "$OUT/install.txt" || fail "install did not report Success"

# The app asks for the permissions it uses before it shows the dashboard, so grant them the way the
# system would; the walk is about login, not about the permission screen.
for p in android.permission.RECEIVE_SMS android.permission.READ_SMS android.permission.SEND_SMS \
         android.permission.READ_PHONE_STATE android.permission.POST_NOTIFICATIONS; do
  adb shell pm grant "$PKG" "$p" >/dev/null 2>&1 || true
done
adb shell dumpsys deviceidle whitelist "+$PKG" >/dev/null 2>&1 || true
adb shell cmd notification allow_listener "$PKG/com.example.sms.NotificationRelayService" >/dev/null 2>&1 || true

adb shell am force-stop "$PKG"
adb shell am start -n "$PKG/com.example.MainActivity" > /dev/null 2>&1 || fail "the app did not start"
sleep 8
shot 01-fresh-install-dashboard

for _ in 1 2 3 4 5 6 7 8; do
  dump_ui
  has_text "$ADMIN_CARD" && break
  adb shell input swipe 540 1600 540 700 300
  sleep 1
done
has_text "$ADMIN_CARD" || fail "the dashboard never offered the admin card"

tap_text "$ADMIN_CARD"
sleep 2
shot 02-admin-login-screen

# This build carries a baked address, so the login screen must not put the address field, its save
# button or the line about it in front of her: there is nothing there for her to do.
dump_ui
has_text "احفظ الرابط" && fail "the server address save button is on the login screen of a build with a baked address"
has_text "مفيش رابط سيرفر محفوظ على الجهاز ده" && fail "the red no-server line is showing on a fresh install"
has_text "توكين الأدمن" || fail "the token field is missing from the login screen"

# The token field, a deliberately wrong token, and the server's own refusal.
tap_text "توكين الأدمن"
adb shell input text "instinct-wrong-token-proof-0000"
sleep 1
shot 03-token-typed
tap_text "دخول"
sleep 8
shot 04-wrong-token-refusal
dump_ui
has_text "$SERVER_REFUSAL" || fail "the artifact did not show the live server's own refusal"

echo "PROOF OK: signed APK installed, opened, reached the admin login, and reached the live backend"
