#!/usr/bin/env bash
# Pulls the pictures the instrumented UI tests take out of the emulator and into app/build/,
# so the CI artifact carries what was actually rendered. Best effort on purpose: a missing
# picture must not turn a green test run red, and a pull that fails must not leave its error
# text sitting in the artifact under a .png name. The first four bytes have to be a PNG header.
set -uo pipefail

PKG="com.aistudio.hisnsms.v8k4m2"
OUT="app/build"
mkdir -p "$OUT"

for name in offline-pin-short-screen.png urgent-failure-banner.png; do
  target="$OUT/$name"
  adb exec-out run-as "$PKG" cat "files/$name" > "$target" 2>/dev/null || true
  if [ -s "$target" ] && [ "$(od -An -tx1 -N4 "$target" | tr -d ' \n')" = "89504e47" ]; then
    printf 'pulled %s (%s bytes)\n' "$name" "$(wc -c < "$target")"
  else
    printf 'no usable %s on the device\n' "$name"
    rm -f "$target"
  fi
done
