#!/usr/bin/env bash
# Run only on the disposable CI emulator. Data and Wi-Fi stay off the entire test.
set -euo pipefail
app=com.aistudio.hisnsms.v8k4m2
runner="$app.test/androidx.test.runner.AndroidJUnitRunner"
test_class=com.example.SmsIngressSmokeTest

# Different text in each segment lets the assertion detect a partial or reordered body.
long_sms="part-one-$(printf '1234567890%.0s' {1..16})-part-two-$(printf 'abcdefghij%.0s' {1..16})-end"

boot_ready() {
  timeout 180 adb wait-for-device
  for _ in {1..90}; do
    if [[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]; then
      adb shell input keyevent 82
      return
    fi
    sleep 2
  done
  return 1
}

instrument() {
  local method="$1"; shift
  local class_method="$test_class#$method"
  if [[ "$method" == ui ]]; then class_method=com.example.IncomingSimSelectorTest#showsTheActiveChoiceInArabic; fi
  adb shell am instrument -w -r -e class "$class_method" "$@" "$runner" | tee /tmp/sms-ingress-instrumentation.log
  grep -Eq '^INSTRUMENTATION_STATUS_CODE: 0' /tmp/sms-ingress-instrumentation.log || return 1
  grep -Eq '^INSTRUMENTATION_CODE: -1' /tmp/sms-ingress-instrumentation.log || return 1
  if grep -Eq '^INSTRUMENTATION_STATUS_CODE: -[1-9]' /tmp/sms-ingress-instrumentation.log; then
    return 1
  fi
}

await_process() {
  for _ in {1..40}; do
    if adb shell pidof "$app"; then return; fi
    sleep 1
  done
  return 1
}

case "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" in
  1) ;;
  *) echo 'Refusing to inject messages outside a disposable emulator'; exit 1 ;;
esac
adb shell svc wifi disable
adb shell svc data disable
./gradlew --no-daemon -PlicenseGate=false :app:installDebug :app:installDebugAndroidTest
instrument ui
adb exec-out run-as "$app" cat files/incoming-sim-verified.png > app/build/incoming-sim-verified.png
python3 -c 'from pathlib import Path; assert Path("app/build/incoming-sim-verified.png").read_bytes().startswith(bytes.fromhex("89504e470d0a1a0a"))'

# The money badge, photographed on the device. This runs here rather than under
# connectedAndroidTest because Gradle uninstalls the app afterwards, which wipes the files
# directory before they can be pulled: the first attempt produced error text instead of
# pictures and still looked green. The PNG signature is checked so that cannot pass again.
adb shell am instrument -w -r -e class com.example.MoneyChatBadgeTest "$runner" | tee /tmp/money-badge-instrumentation.log
grep -Eq '^OK ' /tmp/money-badge-instrumentation.log
for shot in money-badge-approved money-badge-unapproved; do
  adb exec-out run-as "$app" cat "files/$shot.png" > "app/build/$shot.png"
done
python3 -c 'from pathlib import Path
for name in ("money-badge-approved", "money-badge-unapproved"):
    data = Path(f"app/build/{name}.png").read_bytes()
    assert data.startswith(bytes.fromhex("89504e470d0a1a0a")), f"{name} is not a PNG: {data[:80]!r}"
    assert len(data) > 2000, f"{name} is too small to be a screenshot"'

# The PIN screens, photographed the same way.
adb shell am instrument -w -r -e class com.example.OfflinePinScreenShotTest "$runner" | tee /tmp/offline-pin-instrumentation.log
grep -Eq '^OK ' /tmp/offline-pin-instrumentation.log
for shot in offline-pin-setup offline-pin-entry; do
  adb exec-out run-as "$app" cat "files/$shot.png" > "app/build/$shot.png"
done
python3 -c 'from pathlib import Path
for name in ("offline-pin-setup", "offline-pin-entry"):
    data = Path(f"app/build/{name}.png").read_bytes()
    assert data.startswith(bytes.fromhex("89504e470d0a1a0a")), f"{name} is not a PNG: {data[:80]!r}"
    assert len(data) > 2000, f"{name} is too small to be a screenshot"'

# Round seven's UI checks: the unlock button reachable at large text on a short screen, and the
# failure banner. Run and pulled the same way as the rest, because Gradle uninstalls the app after
# connectedAndroidTest and takes the files directory with it.
adb shell am instrument -w -r -e class com.example.UiUxRoundSevenTest "$runner" | tee /tmp/ui-ux-round-seven.log
grep -Eq '^OK ' /tmp/ui-ux-round-seven.log
adb shell am instrument -w -r -e class com.example.RoundThreeLargeTextTest "$runner" | tee /tmp/round-three-large-text.log
grep -Eq '^OK ' /tmp/round-three-large-text.log
for shot in offline-pin-short-screen urgent-failure-banner metric-pills-large-text; do
  adb exec-out run-as "$app" cat "files/$shot.png" > "app/build/$shot.png"
done
python3 -c 'from pathlib import Path
for name in ("offline-pin-short-screen", "urgent-failure-banner", "metric-pills-large-text"):
    data = Path(f"app/build/{name}.png").read_bytes()
    assert data.startswith(bytes.fromhex("89504e470d0a1a0a")), f"{name} is not a PNG: {data[:80]!r}"
    assert len(data) > 2000, f"{name} is too small to be a screenshot"'

# The offline token screen: the ungated build's only way into the offline edition, and the door back
# when the token lapses. Photographed for the same reason as the PIN screens: a lock nobody has
# looked at is a lock nobody has checked.
adb shell am instrument -w -r -e class com.example.OfflineTokenScreenShotTest "$runner" | tee /tmp/offline-token-instrumentation.log
grep -Eq '^OK ' /tmp/offline-token-instrumentation.log
for shot in offline-token-entry offline-token-entry-filled offline-token-renewal; do
  adb exec-out run-as "$app" cat "files/$shot.png" > "app/build/$shot.png"
done
python3 -c 'from pathlib import Path
for name in ("offline-token-entry", "offline-token-entry-filled", "offline-token-renewal"):
    data = Path(f"app/build/{name}.png").read_bytes()
    assert data.startswith(bytes.fromhex("89504e470d0a1a0a")), f"{name} is not a PNG: {data[:80]!r}"
    assert len(data) > 2000, f"{name} is too small to be a screenshot"'

# The admin login screen: the door to the panel that has been in this app all along and, until now,
# could not be reached on a build with no activation screen.
adb shell am instrument -w -r -e class com.example.AdminLoginScreenShotTest "$runner" | tee /tmp/admin-login-instrumentation.log
grep -Eq '^OK ' /tmp/admin-login-instrumentation.log
for shot in admin-login-empty admin-login-filled admin-login-no-server; do
  adb exec-out run-as "$app" cat "files/$shot.png" > "app/build/$shot.png"
done
python3 -c 'from pathlib import Path
for name in ("admin-login-empty", "admin-login-filled", "admin-login-no-server"):
    data = Path(f"app/build/{name}.png").read_bytes()
    assert data.startswith(bytes.fromhex("89504e470d0a1a0a")), f"{name} is not a PNG: {data[:80]!r}"
    assert len(data) > 2000, f"{name} is too small to be a screenshot"'

# The panel itself: the thing she has been asking for, photographed with a live session.
adb shell am instrument -w -r -e class com.example.AdminPanelScreenShotTest "$runner" | tee /tmp/admin-panel-instrumentation.log
grep -Eq '^OK ' /tmp/admin-panel-instrumentation.log
for shot in admin-panel-empty admin-panel-licences; do
  adb exec-out run-as "$app" cat "files/$shot.png" > "app/build/$shot.png"
done
python3 -c 'from pathlib import Path
for name in ("admin-panel-empty", "admin-panel-licences"):
    data = Path(f"app/build/{name}.png").read_bytes()
    assert data.startswith(bytes.fromhex("89504e470d0a1a0a")), f"{name} is not a PNG: {data[:80]!r}"
    assert len(data) > 2000, f"{name} is too small to be a screenshot"'
adb shell pm grant "$app" android.permission.READ_SMS
adb shell pm grant "$app" android.permission.RECEIVE_SMS
instrument arm -e smsIngress arm
instrument checkArmedAfterRelaunch -e smsIngress verify
# The Google APIs test image supports adb root, which can signal the process without
# setting Android's force-stop bit. run-as is not sufficient on this image: /proc hides
# the target from its shell domain even when pidof under adb shell can see it.
adb root
timeout 30 adb wait-for-device
[[ "$(adb shell id -u | tr -d '\r')" == 0 ]]
adb shell am start -W -n "$app/com.example.MainActivity"
adb shell input keyevent KEYCODE_HOME
pid=$(adb shell pidof -s "$app" | tr -d '\r')
[[ "$pid" =~ ^[0-9]+$ ]]
adb shell /system/bin/kill -s KILL "$pid"
for _ in {1..10}; do
  if ! adb shell pidof "$app"; then break; fi
  sleep 1
done
if adb shell pidof "$app"; then
  echo 'Failed to get an ordinary dead process before SMS injection'; exit 1
fi
package_state=$(adb shell dumpsys package "$app")
grep -E 'User 0:.*stopped=false' <<< "$package_state"
adb emu sms send 15551230001 ingress-after-kill
await_process
sleep 8
if ! instrument checkQueue -e expectedSms ingress-after-kill; then
  adb shell dumpsys role | grep -E -A3 'android.app.role.SMS' || true
  adb logcat -d -s InboundSmsHandler GsmInboundSmsHandler SmsBroadcastReceiver AndroidRuntime System.out | tail -160
  exit 1
fi

adb reboot
boot_ready
adb shell svc wifi disable
adb shell svc data disable
# The boot receiver should rearm without anyone reopening the Activity.
await_process
adb emu sms send 15551230001 "$long_sms"
sleep 10
instrument checkQueue -e expectedSms "ingress-after-kill,$long_sms"
