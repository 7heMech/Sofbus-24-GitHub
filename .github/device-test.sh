#!/usr/bin/env bash
# Runs on a CI emulator with the debug APK in ./apk. Temporary, drop before a PR.
set -uo pipefail
mkdir -p device-out
trap 'adb logcat -d > device-out/logcat.txt' EXIT

echo "sofiatraffic.bg from the runner:"
curl -s -m 20 -o /dev/null -w '%{http_code} %{time_total}s\n' https://www.sofiatraffic.bg/bg/get-envs

adb install -r apk/*.apk || exit 1
adb logcat -c
adb shell monkey -p bg.znestorov.sofbus24.main -c android.intent.category.LAUNCHER 1
sleep 8
adb exec-out screencap -p > device-out/launch.png
if adb logcat -d | grep -A15 'FATAL EXCEPTION'; then exit 1; fi
