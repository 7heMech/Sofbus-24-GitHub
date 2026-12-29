#!/usr/bin/env bash
# Starts an emulator with the wanted screen and runs screens.sh
set -euo pipefail
SDK=${ANDROID_HOME:-/usr/local/lib/android/sdk}; export PATH="$SDK/platform-tools:$PATH"
export ANDROID_AVD_HOME=$HOME/.android/avd; mkdir -p "$ANDROID_AVD_HOME"
PACKAGE="system-images;android-$API;google_apis;x86_64"
log() { printf '[emulator %3ds] %s\n' "$SECONDS" "$*"; }
case "$DEVICE" in
  phone) SIZE='840 1600 320' ;; phone-land) SIZE='1600 840 320' ;;
  tablet) SIZE='1200 1920 240' ;; tablet-land) SIZE='1920 1200 240' ;;
esac
read -r WIDTH HEIGHT DENSITY <<< "$SIZE"
{ yes || true; } | "$SDK/cmdline-tools/latest/bin/sdkmanager" --install emulator "$PACKAGE" > /dev/null
echo no | "$SDK/cmdline-tools/latest/bin/avdmanager" create avd --force -n test --package "$PACKAGE" > /dev/null
CONFIG="$ANDROID_AVD_HOME/test.avd/config.ini"; sed -i '/^hw\.lcd\./d;/^hw\.keyboard/d' "$CONFIG"
printf 'hw.cpu.ncore=4\nhw.ramSize=3072\nhw.keyboard=yes\nhw.lcd.width=%s\nhw.lcd.height=%s\nhw.lcd.density=%s\n' "$WIDTH" "$HEIGHT" "$DENSITY" >> "$CONFIG"
log "installed"
adb start-server > /dev/null 2>&1
"$SDK/emulator/emulator" -port 5554 -avd test -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim -no-metrics \
  -camera-back none -camera-front none > emulator.log 2>&1 &
trap 'adb emu kill > /dev/null 2>&1 || true' EXIT
timeout 300 adb wait-for-device
for _ in $(seq 240); do [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] && adb shell pm path android > /dev/null 2>&1 && break; sleep 1; done
# adb is restarted at the end of the boot
for _ in $(seq 20); do adb root > /dev/null 2>&1 && sleep 2 && [ "$(timeout 20 adb shell id -u | tr -d '\r')" = 0 ] && break; sleep 2; done
[ "$(adb shell id -u | tr -d '\r')" = 0 ]
log "started"
bash .github/theme/screens.sh
