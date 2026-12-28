#!/usr/bin/env bash
# Installs the emulator and system image in one sdkmanager call, creates a clean 4-vCPU AVD,
# cold-boots it while downloading the build APK artifact in parallel, and runs device-test.sh.
# Usage:
#   API=36 TARGET=google_apis SHARD=api bash .github/emulator.sh
set -euo pipefail

API=${API:?API required}
TARGET=${TARGET:?TARGET required}
SHARD=${SHARD:-all}
ARCH=${ARCH:-x86_64}
AVD_NAME=${AVD_NAME:-test}
SDK_DIR=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}
export PATH="$SDK_DIR/platform-tools:$PATH"
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
mkdir -p "$ANDROID_AVD_HOME"
EMU="$SDK_DIR/emulator/emulator"
ADB="$SDK_DIR/platform-tools/adb"
AVD_DIR="$ANDROID_AVD_HOME/${AVD_NAME}.avd"
PKG="system-images;android-${API};${TARGET};${ARCH}"
SYSIMG_DIR="$SDK_DIR/system-images/android-${API}/${TARGET}/${ARCH}"
EMU_FLAGS=(-port 5554 -avd "$AVD_NAME" -no-window -gpu swiftshader_indirect -no-snapshot -noaudio -no-boot-anim -no-metrics -camera-back none -camera-front none)

log() { printf '[emu %3ds] %s\n' "$SECONDS" "$*"; }

wait_boot() {
  local deadline=$((SECONDS + 240))
  "$ADB" wait-for-device || true
  while [ "$SECONDS" -lt "$deadline" ]; do
    local boot anim
    boot=$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)
    anim=$("$ADB" shell getprop init.svc.bootanim 2>/dev/null | tr -d '\r' || true)
    if [ "$boot" = "1" ] && { [ "$anim" = "stopped" ] || [ -z "$anim" ]; }; then
      if "$ADB" shell pm path android >/dev/null 2>&1; then
        log "Boot completed (boot=$boot anim=${anim:-none})"
        return 0
      fi
    fi
    sleep 1
  done
  log "ERROR: Timed out waiting for emulator boot"
  tail -n 40 emu-run.log 2>/dev/null || true
  return 1
}

wait_for_apk() {
  local t0=$SECONDS found="" concl=""
  while :; do
    found=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/artifacts?name=apk" \
      --jq '.artifacts[] | select(.expired == false) | .id' 2>/dev/null | head -1 || true)
    if [ -n "$found" ]; then
      log "Artifact 'apk' ready (id=$found, waited $((SECONDS - t0))s); downloading..."
      mkdir -p apk
      # A new artifact is sometimes not found for a few seconds
      for _ in 1 2 3 4 5; do gh run download "$GITHUB_RUN_ID" -R "$GITHUB_REPOSITORY" -n apk -D apk && break; sleep 5; done
      log "Downloaded apk: $(ls -lh apk | tail -n +2 | tr '\n' '; ')"
      return 0
    fi
    concl=$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/jobs?per_page=100" \
      --jq '.jobs[] | select(.name == "build" and .status == "completed") | .conclusion' 2>/dev/null | head -1 || true)
    if [ -n "$concl" ] && [ "$concl" != "success" ]; then
      log "ERROR: build job completed with conclusion=$concl"
      return 1
    fi
    if [ $((SECONDS - t0)) -ge 600 ]; then
      log "ERROR: Timed out waiting for apk artifact"
      return 1
    fi
    sleep 2
  done
}

log "Starting device job (API=$API TARGET=$TARGET SHARD=$SHARD)"
sdkmgr=$(command -v sdkmanager || echo "$SDK_DIR/cmdline-tools/latest/bin/sdkmanager")
avdmgr=$(command -v avdmanager || echo "$SDK_DIR/cmdline-tools/latest/bin/avdmanager")

# Download APK in parallel while sdkmanager installs the emulator and system image
wait_for_apk &
APK_PID=$!

pkgs=()
[ ! -x "$EMU" ] && pkgs+=(emulator)
[ ! -d "$SYSIMG_DIR" ] && pkgs+=("$PKG")
if [ "${#pkgs[@]}" -gt 0 ]; then
  log "Installing ${pkgs[*]} via sdkmanager..."
  { yes || true; } | "$sdkmgr" --install "${pkgs[@]}" --channel=0 >/dev/null
  log "Installed ${pkgs[*]}"
fi

log "Creating clean AVD $AVD_NAME (4 vCPUs)..."
{ echo no || true; } | "$avdmgr" create avd --force -n "$AVD_NAME" --package "$PKG" >/dev/null
printf 'hw.cpu.ncore=4\n' >> "$AVD_DIR/config.ini"
case "$SHARD" in
  # The screen is 420x800dp, so all sizes of the widget fit and the screenshots are sharp
  widget*|sizes*|prefs*|trigger*|tick*)
    sed -i '/^hw\.lcd\./d' "$AVD_DIR/config.ini"
    printf 'hw.lcd.width=840\nhw.lcd.height=1600\nhw.lcd.density=320\n' >> "$AVD_DIR/config.ini" ;;
esac

"$ADB" start-server >/dev/null 2>&1 || true

EMU_PID=""
cleanup() {
  if [ -n "$EMU_PID" ] && kill -0 "$EMU_PID" 2>/dev/null; then
    "$ADB" emu kill >/dev/null 2>&1 || kill "$EMU_PID" 2>/dev/null || true
    wait "$EMU_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT

log "Cold-booting emulator (-no-snapshot)..."
"$EMU" "${EMU_FLAGS[@]}" > emu-run.log 2>&1 &
EMU_PID=$!

wait_boot
[ "$API" = "24" ] && sleep 2
# adb may be restarted at the end of the boot
for _ in 1 2 3 4 5; do "$ADB" wait-for-device shell true && break; sleep 2; done
"$ADB" shell 'settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0; wm dismiss-keyguard >/dev/null 2>&1 || true'

wait "$APK_PID"
log "Emulator and APK ready; starting device-test.sh (SHARD=$SHARD)"

SHARD="$SHARD" bash .github/device-test.sh
