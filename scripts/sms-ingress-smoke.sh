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
  adb shell am instrument -w -e class "$test_class#$method" "$@" "$runner" | tee /tmp/sms-ingress-instrumentation.log
  grep -Fq 'OK (1 test)' /tmp/sms-ingress-instrumentation.log
  if grep -Eq 'INSTRUMENTATION_STATUS_CODE: (-3|-4)' /tmp/sms-ingress-instrumentation.log; then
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
adb shell pm grant "$app" android.permission.READ_SMS
adb shell pm grant "$app" android.permission.RECEIVE_SMS
instrument arm -e smsIngress arm
# An Activity launch clears the initial stopped bit. PM force-stop would test a different contract.
adb shell am start -n "$app/com.example.MainActivity"
adb shell input keyevent KEYCODE_HOME
adb shell am kill "$app"
for _ in {1..15}; do
  if ! adb shell pidof "$app"; then break; fi
  adb shell am kill "$app"
  sleep 1
done
if adb shell pidof "$app"; then
  echo 'Failed to get an ordinary dead process before SMS injection'; exit 1
fi
adb emu sms send 15551230001 ingress-after-kill
await_process
sleep 8
instrument checkQueue -e expectedSms ingress-after-kill

adb reboot
boot_ready
adb shell svc wifi disable
adb shell svc data disable
# The boot receiver should rearm without anyone reopening the Activity.
await_process
adb emu sms send 15551230001 "$long_sms"
sleep 10
instrument checkQueue -e expectedSms "ingress-after-kill,$long_sms"
