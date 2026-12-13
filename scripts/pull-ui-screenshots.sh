#!/usr/bin/env bash
# Pulls the pictures the instrumented UI tests take out of the emulator and into app/build/,
# so the CI artifact carries what was actually rendered. Best effort on purpose: a missing
# picture must not turn a green test run red.
set -uo pipefail

PKG="com.example"
OUT="app/build"
mkdir -p "$OUT"

for name in offline-pin-short-screen.png urgent-failure-banner.png; do
  if adb exec-out run-as "$PKG" cat "files/$name" > "$OUT/$name" 2>/dev/null && [ -s "$OUT/$name" ]; then
    printf 'pulled %s (%s bytes)\n' "$name" "$(wc -c < "$OUT/$name")"
  else
    printf 'no %s on the device\n' "$name"
    rm -f "$OUT/$name"
  fi
done
