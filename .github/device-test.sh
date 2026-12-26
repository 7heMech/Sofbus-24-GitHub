#!/usr/bin/env bash
# Runs on a CI emulator with the debug APK in ./apk. Temporary, drop before a PR.
set -uo pipefail
mkdir -p device-out
trap 'timeout 20 adb logcat -d > device-out/logcat.txt || true' EXIT

PKG="bg.znestorov.sofbus24.main"
AUTH="${PKG}.api"
API_LEVEL="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
FAILURES=0

fail() {
  echo "FAIL: $*" >&2
  FAILURES=$((FAILURES + 1))
}

assert_contains() {
  local label="$1"
  local haystack="$2"
  local needle="$3"
  if printf '%s' "$haystack" | grep -Fq "$needle"; then
    echo "PASS: ${label} (matched '${needle}')"
  else
    echo "FAIL: ${label} (expected '${needle}')" >&2
    echo "  actual: ${haystack}" >&2
    FAILURES=$((FAILURES + 1))
  fi
}

echo "=== Emulator API level: ${API_LEVEL} ==="
echo "sofiatraffic.bg from the runner:"
SOFIA_PROBE="$(curl -s -m 20 -o /dev/null -w '%{http_code} %{time_total}s' https://www.sofiatraffic.bg/bg/get-envs || echo '000 0s')"
echo "${SOFIA_PROBE}"
SOFIA_HTTP_CODE="$(printf '%s' "$SOFIA_PROBE" | awk '{print $1}')"

adb install -r apk/*.apk || exit 1
adb shell pm clear "${PKG}" || true
adb logcat -c

echo "=== 1. Cold ContentProvider queries BEFORE app has ever been opened ==="
STOPS_CYRILLIC="$(timeout 30 adb shell "content query --uri 'content://${AUTH}/v1/stops?query=%D0%BE%D1%80%D0%BB%D0%BE%D0%B2&limit=5'" | tr -d '\r')"
echo "stops?query=орлов:" | tee -a device-out/api-checks.txt
echo "${STOPS_CYRILLIC}" | tee -a device-out/api-checks.txt
assert_contains "cold Cyrillic stop lookup (/v1/stops?query=орлов)" "${STOPS_CYRILLIC}" "ОРЛОВ"

STOPS_NUM="$(timeout 30 adb shell "content query --uri 'content://${AUTH}/v1/stops?query=12&limit=5'" | tr -d '\r')"
echo "stops?query=12:" | tee -a device-out/api-checks.txt
echo "${STOPS_NUM}" | tee -a device-out/api-checks.txt
assert_contains "cold numeric stop lookup (/v1/stops?query=12)" "${STOPS_NUM}" "stop=0012"

echo "=== 2. Privacy gate (default OFF) ==="
SAVED_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/saved'" | tr -d '\r')"
echo "call /v1/saved: ${SAVED_CALL}" | tee -a device-out/api-checks.txt
assert_contains "privacy gate on /v1/saved" "${SAVED_CALL}" "status=access_disabled"

ARR_SAVED_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/arrivals'" | tr -d '\r')"
echo "call /v1/arrivals: ${ARR_SAVED_CALL}" | tee -a device-out/api-checks.txt
assert_contains "privacy gate on /v1/arrivals" "${ARR_SAVED_CALL}" "status=access_disabled"

ARR_LINE_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/arrivals?line=76'" | tr -d '\r')"
echo "call /v1/arrivals?line=76: ${ARR_LINE_CALL}" | tee -a device-out/api-checks.txt
assert_contains "privacy gate on /v1/arrivals?line=76" "${ARR_LINE_CALL}" "status=access_disabled"

SAVED_QUERY="$(timeout 30 adb shell "content query --uri 'content://${AUTH}/v1/saved'" | tr -d '\r')"
assert_contains "/v1/saved returns empty cursor when disabled" "${SAVED_QUERY}" "No result found"

echo "=== 3. Error statuses & input validation ==="
NOT_FOUND_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/arrivals?stop=9999'" | tr -d '\r')"
echo "call stop=9999: ${NOT_FOUND_CALL}" | tee -a device-out/api-checks.txt
assert_contains "unknown stop returns stop_not_found" "${NOT_FOUND_CALL}" "status=stop_not_found"

BAD_STOP_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/arrivals?stop=abc'" | tr -d '\r')"
assert_contains "malformed stop returns bad_request" "${BAD_STOP_CALL}" "status=bad_request"

BAD_TYPE_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/arrivals?stop=0012&type=rocket'" | tr -d '\r')"
assert_contains "invalid type returns bad_request" "${BAD_TYPE_CALL}" "status=bad_request"

BAD_LIMIT_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/arrivals?stop=0012&limit=0'" | tr -d '\r')"
assert_contains "invalid limit returns bad_request" "${BAD_LIMIT_CALL}" "status=bad_request"

BAD_PATH_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/unknown'" | tr -d '\r')"
assert_contains "unknown path returns bad_request" "${BAD_PATH_CALL}" "status=bad_request"

echo "=== 4. Live arrivals query (/v1/arrivals?stop=0012) ==="
ARR_0012_CALL="$(timeout 30 adb shell "content call --uri 'content://${AUTH}' --method query --arg '/v1/arrivals?stop=0012'" | tr -d '\r')"
ARR_0012_QUERY="$(timeout 30 adb shell "content query --uri 'content://${AUTH}/v1/arrivals?stop=0012&limit=5'" | tr -d '\r')"
echo "call /v1/arrivals?stop=0012: ${ARR_0012_CALL}" | tee -a device-out/api-checks.txt
echo "query /v1/arrivals?stop=0012&limit=5:" | tee -a device-out/api-checks.txt
echo "${ARR_0012_QUERY}" | tee -a device-out/api-checks.txt
if [ "${SOFIA_HTTP_CODE}" = "200" ]; then
  if printf '%s' "${ARR_0012_CALL}" | grep -Eq "status=(ok|no_arrivals)"; then
    echo "PASS: live arrivals returned valid non-error status"
  else
    echo "NOTE: runner reached get-envs (HTTP 200), but emulator got: ${ARR_0012_CALL}"
    if printf '%s' "${ARR_0012_CALL}" | grep -Fq "status=network_error"; then
      echo "NOTE: emulator network could not complete getVirtualTable (reported as network_error)"
    else
      fail "unexpected live arrivals status: ${ARR_0012_CALL}"
    fi
  fi
else
  echo "NOTE: runner could not reach sofiatraffic.bg (HTTP ${SOFIA_HTTP_CODE}); skipping live arrivals pass check"
fi

echo "=== 5. Tasker / Locale FIRE_SETTING broadcast (cold, privacy gate) ==="
TASKER_OUT="$(timeout 30 adb shell "am broadcast -a com.twofortyfouram.locale.intent.action.FIRE_SETTING -n ${PKG}/bg.znestorov.sofbus24.automation.tasker.TaskerFireReceiver" | tr -d '\r')"
echo "Tasker broadcast: ${TASKER_OUT}" | tee -a device-out/api-checks.txt
assert_contains "Tasker receiver returns RESULT_CODE_FAILED (2) when saved stops disabled" "${TASKER_OUT}" "result=2"

echo "=== 6. Tasker config screen smoke test ==="
timeout 20 adb shell "am start -a com.twofortyfouram.locale.intent.action.EDIT_SETTING -n ${PKG}/bg.znestorov.sofbus24.automation.tasker.TaskerEditActivity" || true
sleep 3
adb exec-out screencap -p > device-out/tasker-edit.png || true

echo "=== 7. Deep links (cold start + bad input safety) ==="
adb shell am force-stop "${PKG}"
timeout 20 adb shell "am start -a android.intent.action.VIEW -d 'sofbus24://stop/0012'"
sleep 5
TOP_ACT="$(timeout 20 adb shell "dumpsys activity activities | grep -E 'mResumedActivity|mFocusedActivity|topResumedActivity'" | tr -d '\r' || true)"
echo "Top activity after sofbus24://stop/0012: ${TOP_ACT}" | tee -a device-out/api-checks.txt
assert_contains "deep link opens VirtualBoardsTime" "${TOP_ACT}" "VirtualBoardsTime"
adb exec-out screencap -p > device-out/deeplink-0012.png || true

timeout 20 adb shell "am start -a android.intent.action.VIEW -d 'sofbus24://stop/0012?line=76'"
sleep 4
timeout 20 adb shell "am start -a android.intent.action.VIEW -d 'sofbus24://stop/invalid'"
sleep 2
timeout 20 adb shell "am start -a android.intent.action.VIEW -d 'sofbus24://bad'"
sleep 2

echo "=== 8. Standard launcher smoke test ==="
adb shell am force-stop "${PKG}"
timeout 20 adb shell monkey -p "${PKG}" -c android.intent.category.LAUNCHER 1
sleep 8
adb exec-out screencap -p > device-out/launch.png || true

if [ "${API_LEVEL}" -ge 36 ]; then
  echo "=== 9. Android 16+ AppFunctions check (API ${API_LEVEL}) ==="
  timeout 20 adb shell cmd app_function help > device-out/appfunctions-help.txt 2>&1 || true
  APPFN_LIST=""
  APPFN_DUMP=""
  for i in 1 2 3 4 5 6; do
    APPFN_LIST="$(timeout 20 adb shell cmd app_function list-app-functions --package "${PKG}" 2>&1 | tr -d '\r' || true)"
    APPFN_DUMP="$(timeout 20 adb shell dumpsys app_function 2>&1 | tr -d '\r' || true)"
    if printf '%s\n%s' "${APPFN_LIST}" "${APPFN_DUMP}" | grep -Fq "getArrivals"; then
      break
    fi
    sleep 3
  done
  {
    echo "--- cmd app_function list-app-functions ---"
    echo "${APPFN_LIST}"
    echo "--- dumpsys app_function (filtered) ---"
    printf '%s\n' "${APPFN_DUMP}" | grep -n -C 5 "sofbus24\|getArrivals\|listSavedStops\|findStops" || true
  } | tee device-out/appfunctions.txt

  COMBINED_APPFN="${APPFN_LIST}"$'\n'"${APPFN_DUMP}"
  assert_contains "AppFunctions indexed listSavedStops" "${COMBINED_APPFN}" "listSavedStops"
  assert_contains "AppFunctions indexed getArrivals" "${COMBINED_APPFN}" "getArrivals"
  assert_contains "AppFunctions indexed findStops" "${COMBINED_APPFN}" "findStops"
fi

if timeout 20 adb logcat -d | grep -A15 'FATAL EXCEPTION'; then
  fail "FATAL EXCEPTION observed in logcat"
fi

if [ "${FAILURES}" -ne 0 ]; then
  echo "Device checks finished with ${FAILURES} failure(s)." >&2
  exit 1
fi
echo "All device checks passed."
