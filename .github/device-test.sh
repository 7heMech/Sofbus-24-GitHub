#!/usr/bin/env bash
# Runs on a CI emulator with the debug APK (and optionally prebuilt probe aligned.apk) in ./apk.
# Supports SHARD=all (default), api, widget, sizes, extras.
# Temporary, drop before a PR.
set -uo pipefail
mkdir -p device-out

# Nothing should be able to hang the whole job
export PATH="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}/platform-tools:$PATH"
ADB=$(command -v adb)
adb() { timeout 60 "$ADB" "$@"; }

SHARD=${SHARD:-all}
WORK_DIR=$(mktemp -d)
PAR_DIR="$WORK_DIR/par"
mkdir -p "$PAR_DIR"
trap 'adb logcat -d > "device-out/logcat-${SHARD}.txt"; rm -rf "$WORK_DIR"' EXIT
PKG=bg.znestorov.sofbus24.main
API=content://$PKG.api
SDK=""
for _ in $(seq 1 10); do
  SDK=$(adb shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
  grep -qE '^[0-9]+$' <<<"$SDK" && break
  sleep 1
done
FAILED=0
UI=""
TOP=""

pass() { echo "PASS: $1"; }
fail() { echo "FAIL: $1"; echo "      got: ${2:0:600}"; FAILED=$((FAILED + 1)); }
# check NAME REGEX TEXT
check() { if grep -qE -- "$2" <<<"$3"; then pass "$1"; else fail "$1 (expected /$2/)" "$3"; fi; }
query() { adb shell "content query --uri '$API$1' ${2:-}" 2>&1 | tr -d '\r'; }
status() { adb shell "content call --uri $API --method status --arg '$1'" 2>&1 | tr -d '\r'; }
stop_app() { adb shell am force-stop $PKG; }
# The files are written as the application, while it is stopped
write_file() { adb shell "run-as $PKG sh -c 'mkdir -p $(dirname "$1") && cat > $1'" < "$2"; }

ensure_root() {
  if [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" != "0" ]; then
    adb root > /dev/null
    "$ADB" wait-for-device
    for _ in $(seq 1 20); do
      [ "$(adb shell id -u 2>/dev/null | tr -d '\r')" = "0" ] && break
      sleep 0.5
    done
  fi
}

preferences() { # allowed language [time type] [theme]
  stop_app
  cat > "$WORK_DIR/prefs.xml" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="automationSavedStops" value="$1" />
    <string name="appLanguage">$2</string>
    <string name="timeType">${3:-timeRemaining}</string>
    <string name="sofbusTheme">${4:-sofbusThemeLight}</string>
</map>
XML
  write_file shared_prefs/${PKG}_preferences.xml "$WORK_DIR/prefs.xml"
}

favourites() { # stop numbers
  stop_app
  rm -f "$WORK_DIR/favourites.db"
  python3 - "$WORK_DIR/favourites.db" "$@" <<'PY'
import sqlite3, sys
db = sqlite3.connect(sys.argv[1])
db.execute('CREATE TABLE favourites (id INTEGER PRIMARY KEY, name TEXT NOT NULL, latitude TEXT NOT NULL, longitude TEXT NOT NULL, codeo TEXT NOT NULL, date_added TEXT NOT NULL, date_last_access TEXT NOT NULL, usage_count INTEGER NOT NULL, position INTEGER NOT NULL)')
for i, stop in enumerate(sys.argv[2:]):
    db.execute('INSERT INTO favourites VALUES (?,?,?,?,?,?,?,?,?)', (int(stop), 'ЛЮБИМА %s' % stop, '42.7', '23.3', '', '', '', 0, i + 1))
db.execute('PRAGMA user_version = 3')
db.commit()
PY
  adb shell "run-as $PKG rm -f databases/favourites.db-journal databases/favourites.db-wal databases/favourites.db-shm"
  write_file databases/favourites.db "$WORK_DIR/favourites.db"
}

probe() {
  local args=
  for arg in "${@:2}"; do args="$args -e ${arg%%=*} '${arg#*=}'"; done
  adb shell "am instrument -w -e mode $1 $args probe.app/probe.app.Probe" 2>&1 | tr -d '\r' | sed -n 's/^INSTRUMENTATION_RESULT: probe=//p;/^INSTRUMENTATION_[FA]/p'
}

top() { adb shell dumpsys activity activities | grep -E 'mResumedActivity|ResumedActivity:' | head -2; }

wait_top() { # REGEX [TIMEOUT_SEC=10]
  local pattern="$1" deadline=$((SECONDS + ${2:-10}))
  while :; do
    TOP=$(top)
    grep -qE -- "$pattern" <<<"$TOP" && return 0
    [ "$SECONDS" -ge "$deadline" ] && return 1
    sleep 0.3
  done
}

screen() { # the texts and the ids on the screen (single adb round-trip)
  adb shell 'uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 && cat /data/local/tmp/ui.xml' 2>/dev/null
}

wait_screen() { # REGEX [TIMEOUT_SEC=15]
  local pattern="$1" deadline=$((SECONDS + ${2:-15}))
  while :; do
    UI=$(screen)
    grep -qE -- "$pattern" <<<"$UI" && return 0
    [ "$SECONDS" -ge "$deadline" ] && return 1
    sleep 1
  done
}

wait_screen_gone() { # REGEX [TIMEOUT_SEC=10]
  local pattern="$1" deadline=$((SECONDS + ${2:-10}))
  while :; do
    UI=$(screen)
    grep -qE -- "$pattern" <<<"$UI" || return 0
    [ "$SECONDS" -ge "$deadline" ] && return 1
    sleep 1
  done
}

# tap REGEX [MAX_TRIES=5] [POST_SLEEP=0.5]
# If UI_HINT is set, checks it first before dumping the screen again.
tap() {
  local pattern="$1" tries="${2:-5}" post="${3:-0.5}" xy="" i ui
  for i in $(seq 1 "$tries"); do
    if [ "$i" = 1 ] && [ -n "${UI_HINT:-}" ]; then
      ui="$UI_HINT"
    else
      ui=$(screen)
    fi
    xy=$(grep -oE '<node [^>]*>' <<<"$ui" | grep -E -- "$pattern" | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
    [ -n "$xy" ] && break
    [ "$i" -lt "$tries" ] && sleep 1
  done
  UI_HINT=""
  [ -n "$xy" ] || { echo "not found: $pattern"; return 1; }
  set -- $xy
  adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
  [ "$post" != "0" ] && sleep "$post"
}

shot() { adb exec-out screencap -p > "$WORK_DIR/$1.png" && mv -f "$WORK_DIR/$1.png" "device-out/$1.png"; }

wait_net_down() {
  [ "$SDK" -lt 26 ] && ensure_root
  adb shell 'svc wifi disable; svc data disable'
  for _ in $(seq 1 30); do
    adb shell dumpsys connectivity | grep -q 'Active default network: none' && break
    sleep 0.5
  done
}

wait_net_up() {
  adb shell 'svc wifi enable; svc data enable'
  for _ in $(seq 1 30); do
    adb shell dumpsys connectivity | grep -q 'Active default network: none' || break
    sleep 0.5
  done
  for _ in $(seq 1 15); do
    grep -q network_error <<<"$(status '/v1/arrivals?stop=0012')" || break
    sleep 1
  done
}

# Bounded parallel execution for independent read-only checks
PAR_PIDS=()
par_run() { # OUTFILE CMD...
  local out="$1"; shift
  while [ "${#PAR_PIDS[@]}" -ge 2 ]; do
    wait "${PAR_PIDS[0]}" || true
    PAR_PIDS=("${PAR_PIDS[@]:1}")
  done
  ("$@" > "$out") &
  PAR_PIDS+=($!)
}
par_wait() {
  local p
  for p in "${PAR_PIDS[@]+"${PAR_PIDS[@]}"}"; do wait "$p" || true; done
  PAR_PIDS=()
}

ROW='text="[^"]+" resource-id="[^"]*arrivals_widget_direction"'
LATER_VIEW='text="[0-9]+((, |&#10;)[0-9]+)?" resource-id="[^"]*arrivals_widget_later"'
TIME_VIEW='text=":[0-9]{2}" resource-id="[^"]*arrivals_widget_time"'
NEXT_TIME_VIEW='text="([0-9]{2})?:[0-9]{2}[0-9: ]*" resource-id="[^"]*arrivals_widget_next_time"'
MINUTES_VIEW='text="[0-9]{1,3}" resource-id="[^"]*arrivals_widget_minutes"'
CLOCK_VIEW='text="[0-9]{2}:[0-9]{2}" resource-id="[^"]*arrivals_widget_minutes"'

SETUP_ROW='arrivals_widget_setup_row"'
setup_number() { echo "text=\"$1\" resource-id=\"[^\"]*arrivals_widget_setup_number\""; }
# Choose a favourite stop
configure() {
  tap "$(setup_number 1287)" 10 0.5 && shot widget-settings && tap arrivals_widget_setup_save 5 0.3
}
# The size of the widget in dp
resize() { adb shell am start -f 0x20000000 -n probe.app/.WidgetHost --ei w "$1" --ei h "$2" > /dev/null; sleep 1; }
absent() { if grep -qE -- "$2" <<<"$UI"; then fail "$1" "$UI"; else pass "$1"; fi; }
new_widget() {
  adb shell am start -W -f 0x10008000 -n probe.app/.WidgetHost > /dev/null
  wait_top 'ArrivalsWidgetActivity' 10
}
# Change the setting as a user and return to the widget, which should be already changed
choose_time() {
  adb shell am start -W -n $PKG/.Preferences > /dev/null
  wait_top 'Preferences' 8
  tap 'text="Extracted information"' 5 0.5
  tap "text=\"$1\"" 5 0.5
  adb shell am start -f 0x20000000 -n probe.app/.WidgetHost > /dev/null
}
type_query() {
  local i
  for i in 1 2 3; do
    tap 'arrivals_widget_setup_query' 5 0.3; adb shell input text "$1"
    wait_screen "text=\"$1\" resource-id=\"[^\"]*arrivals_widget_setup_query\"" 5 && break
    tap 'arrivals_widget_setup_clear' 1 0.3
  done
  # The favourite stops are replaced with the found ones
  wait_screen_gone 'text="(Favorites|Любими)" resource-id="[^"]*arrivals_widget_setup_header"' 10
}
choose_stop() { type_query "$1"; UI_HINT="$UI" tap "$SETUP_ROW" 5 0.7; }
type_stop() { choose_stop "$1"; tap arrivals_widget_setup_save 5 0.3; }
widget_settings() { adb shell "run-as $PKG cat shared_prefs/arrivals_widget.xml" 2>&1; }
delete_widgets() {
  # Without -W: WidgetHost finishes in onCreate() on delete, which hangs 'am start -W' on API 24
  adb shell am start -f 0x10008000 -n probe.app/.WidgetHost --ez delete true > /dev/null
  for _ in $(seq 1 20); do
    grep -q 'stop_' <<<"$(widget_settings)" || break
    sleep 0.4
  done
}

# Precompiled probe APK from build job (falls back to local compile if absent)
PROBE_APK=""
if [ -f apk/aligned.apk ]; then
  PROBE_APK=apk/aligned.apk
else
  SDK_DIR=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
  TOOLS=$(ls -d "$SDK_DIR"/build-tools/* | sort -V | tail -1)
  JAR=$(ls -d "$SDK_DIR"/platforms/android-36*/android.jar | sort -V | tail -1)
  mkdir -p probe-out/classes
  javac -Xlint:none -nowarn -source 8 -target 8 -cp "$JAR" -d probe-out/classes .github/probe/*.java
  "$TOOLS/d8" --min-api 24 --lib "$JAR" --output probe-out $(find probe-out/classes -name '*.class')
  "$TOOLS/aapt2" link -o probe-out/probe.apk -I "$JAR" --manifest .github/probe/AndroidManifest.xml
  (cd probe-out && zip -q probe.apk classes.dex)
  keytool -genkeypair -keystore probe-out/key -storepass android -alias a -keyalg RSA -dname CN=probe 2>/dev/null
  "$TOOLS/zipalign" -f 4 probe-out/probe.apk probe-out/aligned.apk
  "$TOOLS/apksigner" sign --ks probe-out/key --ks-pass pass:android probe-out/aligned.apk
  PROBE_APK=probe-out/aligned.apk
fi

APP_APK=$(ls apk/*.apk | grep -v '/aligned\.apk$' | head -1)

echo "sofiatraffic.bg from the runner:"
curl -s -m 20 -o /dev/null -w '%{http_code} %{time_total}s\n' https://www.sofiatraffic.bg/bg/get-envs &
CURL_PID=$!

install_apk() {
  timeout 25 "$ADB" install -r "$1" || { sleep 2; adb install -r "$1"; } || exit 1
}

install_apk "$APP_APK"
install_apk "$PROBE_APK"
adb logcat -c
wait "$CURL_PID" || true

# ==============================================================================
# Section runners (composable into shards)
# ==============================================================================

run_api_core() {
  echo "=== The application has never been opened"
  # Run first query sequentially to initialize sofbus24.db cleanly
  check "find stops" 'stop=1287, stop_name=ПЛ. ОРЛОВ МОСТ, type=[a-z,]+, lat=42\.[0-9]+, lon=23\.' "$(query '/v1/stops?query=орлов')"
  par_run "$PAR_DIR/n1" query '/v1/stops?query=orlov'
  par_run "$PAR_DIR/n2" query '/v1/stops?query=12'
  par_run "$PAR_DIR/n3" query '/v1/stops?query=орлов&type=metro'
  par_run "$PAR_DIR/n4" status '/v1/stops?query=орлов&limit=2'
  par_run "$PAR_DIR/n5" status '/v1/stops?query=qqqq'
  par_run "$PAR_DIR/n6" status '/v1/stops?query=%27%20OR%201=1%20--'
  par_wait
  check "find stops in Latin" 'stop=1287' "$(cat "$PAR_DIR/n1")"
  check "exact number is first" 'Row: 0 stop=0012' "$(cat "$PAR_DIR/n2")"
  check "find metro only" 'Row: 0 stop=100308.*type=metro' "$(cat "$PAR_DIR/n3")"
  check "limit" 'count=2' "$(cat "$PAR_DIR/n4")"
  check "nothing found" 'status=stop_not_found' "$(cat "$PAR_DIR/n5")"
  check "SQL is not injected" 'status=stop_not_found' "$(cat "$PAR_DIR/n6")"

  echo "=== Privacy (the default is off)"
  par_run "$PAR_DIR/p1" status /v1/saved
  par_run "$PAR_DIR/p2" query /v1/saved
  par_run "$PAR_DIR/p3" status /v1/arrivals
  par_run "$PAR_DIR/p4" query /v1/arrivals
  par_run "$PAR_DIR/p5" status '/v1/arrivals?line=76'
  par_run "$PAR_DIR/p6" query '/v1/arrivals?line=76'
  par_wait
  PROBE=$(probe cursor "uri=$API/v1/arrivals")
  check "/v1/saved is disabled" 'status=access_disabled' "$(cat "$PAR_DIR/p1")"
  check "/v1/saved has no rows" 'No result found' "$(cat "$PAR_DIR/p2")"
  check "/v1/arrivals is disabled" 'status=access_disabled' "$(cat "$PAR_DIR/p3")"
  check "/v1/arrivals has no rows" 'No result found' "$(cat "$PAR_DIR/p4")"
  check "/v1/arrivals?line=76 is disabled" 'status=access_disabled' "$(cat "$PAR_DIR/p5")"
  check "/v1/arrivals?line=76 has no rows" 'No result found' "$(cat "$PAR_DIR/p6")"
  check "the message names the switch" 'message=.*„Споделяне на любимите“' "$(cat "$PAR_DIR/p1")"
  check "extras of the cursor in another application" 'status=access_disabled message=Достъпът .* count=0' "$PROBE"

  echo "=== Bad input"
  par_run "$PAR_DIR/b1" status '/v1/arrivals?stop=abc'
  par_run "$PAR_DIR/b2" status '/v1/arrivals?stop='
  par_run "$PAR_DIR/b3" status '/v1/arrivals?stop=0012&line=%25line1'
  par_run "$PAR_DIR/b4" status '/v1/arrivals?stop=0012&type=ship'
  par_run "$PAR_DIR/b5" status '/v1/arrivals?stop=0012&limit=0'
  par_run "$PAR_DIR/b6" status '/v1/arrivals?stop=0012&lines=76'
  par_run "$PAR_DIR/b7" status '/v2/x'
  par_run "$PAR_DIR/b8" status '/v1/stops'
  par_run "$PAR_DIR/b9" query '/v1/stops?query=орлов' '--projection nope'
  par_run "$PAR_DIR/b10" status '/v1/arrivals?stop=9999'
  par_run "$PAR_DIR/b11" bash -c "timeout 60 '$ADB' shell 'content delete --uri $API/v1/saved' 2>&1"
  par_wait
  check "stop=abc" 'status=bad_request' "$(cat "$PAR_DIR/b1")"
  check "stop is empty" 'status=bad_request' "$(cat "$PAR_DIR/b2")"
  check "line=%line1" 'status=bad_request' "$(cat "$PAR_DIR/b3")"
  check "type=ship" 'status=bad_request' "$(cat "$PAR_DIR/b4")"
  check "limit=0" 'status=bad_request' "$(cat "$PAR_DIR/b5")"
  check "unknown parameter" 'status=bad_request' "$(cat "$PAR_DIR/b6")"
  check "unknown path" 'status=bad_request' "$(cat "$PAR_DIR/b7")"
  check "missing query" 'status=bad_request' "$(cat "$PAR_DIR/b8")"
  check "unknown column" 'No result found' "$(cat "$PAR_DIR/b9")"
  check "unknown stop" 'status=stop_not_found' "$(cat "$PAR_DIR/b10")"
  check "delete" 'read only' "$(cat "$PAR_DIR/b11")"

  echo "=== Live arrivals"
  LIVE=$(status '/v1/arrivals?stop=0012')
  echo "$LIVE"
  if grep -q 'status=network_error' <<<"$LIVE"; then
    echo "SKIP: the emulator can't reach sofiatraffic.bg, the live results are NOT checked"
    NETWORK=0
  else
    NETWORK=1
    check "status of a stop" 'status=(ok|no_arrivals)' "$LIVE"
    # Populate 1287 arrivals once, then check projections in parallel
    ARR1287=$(query '/v1/arrivals?stop=1287')
    head -5 <<<"$ARR1287"
    par_run "$PAR_DIR/l2" query '/v1/arrivals?stop=1287' '--projection minutes'
    par_run "$PAR_DIR/l3" query '/v1/arrivals?stop=1287&limit=1' '--projection line'
    par_run "$PAR_DIR/l4" query '/v1/arrivals?stop=100007'
    par_wait
    check "types of the columns" 'status=ok .*minutes:1 time:3 epoch_ms:1 text:3' "$(probe cursor "uri=$API/v1/arrivals?stop=1287")"
    check "arrivals" 'Row: 0 stop=1287, stop_name=ПЛ. ОРЛОВ МОСТ, line=[^,]+, type=(bus|tram|trolley), direction=.+, minutes=[0-9]+, time=[0-9]{2}:[0-9]{2}, epoch_ms=[0-9]{13}, text=.+\.$' "$ARR1287"
    MINUTES=$(grep -oE '[0-9]+$' "$PAR_DIR/l2")
    [ "$MINUTES" = "$(sort -n <<<"$MINUTES")" ] && pass "sorted by minutes" || fail "sorted by minutes" "$MINUTES"
    LINE=$(sed 's/.*line=//' "$PAR_DIR/l3")
    check "one line ($LINE)" "^0*$(query "/v1/arrivals?stop=1287&line=$LINE" '--projection line' | grep -vc "line=$LINE\$")$" "0"
    check "metro" 'type=metro' "$(cat "$PAR_DIR/l4")"
  fi

  echo "=== Saved stops"
  favourites 1287 0012 6824
  preferences false bg
  check "still disabled" 'status=access_disabled' "$(status /v1/saved)"
  preferences true bg
  SAVED=$(query /v1/saved)
  echo "$SAVED"
  check "saved stops" 'Row: 0 stop=1287, stop_name=ЛЮБИМА 1287, type=[a-z,]+, lat=42.7, lon=23.3' "$SAVED"
  check "order of the user" 'Row: 1 stop=0012' "$SAVED"
  if [ "$NETWORK" = 1 ]; then
    par_run "$PAR_DIR/s1" status /v1/arrivals
    par_run "$PAR_DIR/s2" query '/v1/arrivals?limit=5'
    par_run "$PAR_DIR/s3" status '/v1/arrivals?line=6&type=tram'
    par_wait
    check "arrivals at saved stops" 'status=ok' "$(cat "$PAR_DIR/s1")"
    cat "$PAR_DIR/s2"
    check "line at saved stops" 'status=(ok|no_arrivals)' "$(cat "$PAR_DIR/s3")"
  fi
  wait_net_down
  stop_app
  par_run "$PAR_DIR/nn1" status '/v1/arrivals?stop=0012'
  par_run "$PAR_DIR/nn2" status '/v1/arrivals'
  par_wait
  check "no network" 'status=network_error' "$(cat "$PAR_DIR/nn1")"
  check "no network at saved stops" 'status=network_error' "$(cat "$PAR_DIR/nn2")"
  wait_net_up
  preferences true en
  par_run "$PAR_DIR/e1" status '/v1/arrivals?stop=9999'
  par_run "$PAR_DIR/e2" query '/v1/stops?query=1287'
  par_wait
  check "English message" 'message=There is no stop' "$(cat "$PAR_DIR/e1")"
  check "English stop names" 'stop_name=PL\. ORLOV MOST' "$(cat "$PAR_DIR/e2")"

  echo "=== Tasker plugin"
  check "edit activity" "$PKG/bg.znestorov.sofbus24.automation.AutomationPluginActivity" \
    "$(adb shell cmd package query-activities --brief -a com.twofortyfouram.locale.intent.action.EDIT_SETTING 2>&1)"
  check "fire receiver" "AutomationPluginReceiver" "$(adb shell dumpsys package $PKG | grep -A2 FIRE_SETTING)"
  if [ "$NETWORK" = 1 ]; then
    VARIABLES=$(probe fire stop=1287)
    echo "$VARIABLES" | cut -c1-1200
    check "plugin variables" 'code=-1 .*%count=[0-9]+ .*%line1=[^ ]+ .*%minutes1=[0-9]+ .*%status=ok .*%stop1=1287 .*%text=.*\..*%time1=[0-9:]{5}' "$VARIABLES"
  fi
  check "plugin error" 'code=2 .*%errmsg=There is no stop.*%status=stop_not_found' "$(probe fire stop=9999)"
  check "plugin with an unknown variable" 'code=2 .*%status=bad_request' "$(probe fire stop=0012 line=%line1)"
  preferences false en
  check "plugin respects the switch" 'code=2 .*%errmsg=The access.*%status=access_disabled' "$(probe fire line=76)"
  adb shell am start -W -n $PKG/bg.znestorov.sofbus24.automation.AutomationPluginActivity -a com.twofortyfouram.locale.intent.action.EDIT_SETTING
  wait_top 'AutomationPluginActivity' 8
  sleep 0.5
  adb exec-out screencap -p > device-out/plugin.png

  echo "=== Links"
  for link in 'sofbus24://stop/0012' 'sofbus24://stop/0012?line=6' 'sofbus24://stop/100007'; do
    stop_app
    adb shell "am start -W -a android.intent.action.VIEW -d '$link'"
    wait_top 'VirtualBoardsTime' 10
    check "$link" 'VirtualBoardsTime' "$TOP"
    sleep 1.5
    adb exec-out screencap -p > "device-out/link-$(tr -c 'a-z0-9\n' '-' <<<"$link").png"
  done
  for link in 'sofbus24://stop/9999' 'sofbus24://stop/abc' 'sofbus24://stop' 'sofbus24://stop/1/2' 'sofbus24://stop/0012?line=%25%27'; do
    stop_app
    # Without -W: StopLinkActivity finishes before drawing on invalid links, which hangs 'am start -W' on API 24
    adb shell "am start -a android.intent.action.VIEW -d '$link'" > /dev/null
    # A link that is wrongly accepted needs time to open the arrivals
    sleep 2
    for _ in $(seq 1 10); do
      TOP=$(top)
      grep -q 'StopLinkActivity' <<<"$TOP" || break
      sleep 0.3
    done
    if [ -z "$TOP" ] || grep -q $PKG <<<"$TOP"; then fail "bad link $link" "$TOP"; else pass "bad link $link"; fi
  done
  adb shell "am start -n $PKG/bg.znestorov.sofbus24.automation.StopLinkActivity" > /dev/null
  adb shell "am start -n $PKG/bg.znestorov.sofbus24.automation.StopLinkActivity -d mailto:x" > /dev/null
  sleep 1
}

run_widget_core() {
  echo "=== Widget"
  preferences true en
  adb shell appwidget grantbind --package probe.app --user 0
  adb shell am start -W -f 0x10008000 -n probe.app/.WidgetHost --ez countdown true > /dev/null
  sleep 3
  adb logcat -d -s WidgetHost | grep countdown
  new_widget
  check "widget settings are opened" 'ArrivalsWidgetActivity' "$TOP"
  wait_screen "$(setup_number 1287)" 15 || true
  shot setup-favourites
  check "setup shows the favourite stops" "$(setup_number 0012)" "$UI"
  absent "widget needs a stop" 'arrivals_widget_setup_save'
  type_query orlov; shot setup-search
  check "setup finds stops by name" "$(setup_number 1288)" "$UI"
  tap arrivals_widget_setup_clear 5 0.5
  type_query 99999; shot setup-nothing
  check "setup finds nothing" '99999.*arrivals_widget_setup_empty' "$UI"
  absent "a missing stop can't be chosen" "$SETUP_ROW"
  tap arrivals_widget_setup_clear 5 0.5
  wait_screen "$(setup_number 6824)" 8 || true
  check "setup shows the favourite stops again" "$(setup_number 6824)" "$UI"
  configure
  if [ "$NETWORK" = 1 ]; then
    wait_screen "$MINUTES_VIEW" 15 || true
  else
    wait_screen 'text="PL\. ORLOV MOST"' 15 || true
  fi
  shot widget
  adb logcat -d -s WidgetHost | grep size=
  check "widget is configured" 'configured=-1' "$(adb logcat -d -s WidgetHost)"
  check "widget settings are saved" 'stop_[0-9]+">1287<' "$(widget_settings)"
  check "widget shows the stop" 'text="PL. ORLOV MOST"' "$UI"
  check "widget shows the number of the stop" 'text="1287" resource-id="[^"]*arrivals_widget_stop_number"' "$UI"
  if [ "$NETWORK" = 1 ]; then
    check "widget shows the minutes" "$MINUTES_VIEW" "$UI"
    check "widget shows the later vehicles" "$LATER_VIEW" "$UI"
    absent "widget doesn't show the times by default" "$TIME_VIEW"
    resize 280 74; UI=$(screen); shot widget-low
    check "low widget shows the minutes" "$MINUTES_VIEW" "$UI"
    check "low widget shows the stop" 'text="PL. ORLOV MOST"' "$UI"
    resize 110 74; UI=$(screen); shot widget-smallest
    check "smallest widget shows the minutes" "$MINUTES_VIEW" "$UI"
    absent "smallest widget has no title" 'arrivals_widget_stop'
    resize 280 233

    ensure_root
    choose_time 'Time of arrival'
    wait_screen "$CLOCK_VIEW" 8; shot widget-arrival
    check "widget shows only the times" "$CLOCK_VIEW" "$UI"
    absent "widget doesn't show the minutes" "$MINUTES_VIEW"
    choose_time 'Both times'
    wait_screen "$TIME_VIEW" 8; shot widget-both
    check "widget shows the minutes and the times" "$MINUTES_VIEW" "$UI"
    check "widget shows the time" "$TIME_VIEW" "$UI"
    check "widget shows the time of the next vehicle" "$NEXT_TIME_VIEW" "$UI"
    choose_time 'Remaining time'
    wait_screen_gone "$TIME_VIEW" 8
    absent "widget shows only the minutes again" "$TIME_VIEW"
    check "widget has minutes again" "$MINUTES_VIEW" "$UI"

    # Wait for the 30s cache to expire (must not be shortened)
    sleep 32
    wait_net_down
    UI_HINT="$UI" tap arrivals_widget_refresh 5 0.3
    wait_screen 'arrivals_widget_text' 15 || true
    shot widget-no-network
    check "widget shows the error" 'arrivals_widget_text' "$UI"
    absent "widget replaces the old arrivals" "$MINUTES_VIEW"
    wait_net_up
    UI_HINT="$UI" tap arrivals_widget_refresh 5 0.3
    if ! wait_screen "$MINUTES_VIEW" 10; then
      echo "NOTE: tapped again, the first tap may have joined the request that was started offline"
      UI_HINT="$UI" tap arrivals_widget_refresh 5 0.3
      wait_screen "$MINUTES_VIEW" 15 || true
    fi
    check "widget is refreshed" "$MINUTES_VIEW" "$UI"
  fi
  UI_HINT="$UI" tap 'arrivals_widget_stop"' 5 0.3
  wait_top 'VirtualBoardsTime' 10
  check "widget opens the arrivals" 'VirtualBoardsTime' "$TOP"
  shot widget-tapped
  delete_widgets
  if grep -qE '(stop|line|type|data)_' <<<"$(widget_settings)"; then fail "settings of a deleted widget" "$(widget_settings)"; else pass "settings of a deleted widget"; fi
}

run_widget_metro_dark() {
  if [ "$NETWORK" = 1 ]; then
    echo "=== Widget metro dark"
    preferences true bg
    adb shell appwidget grantbind --package probe.app --user 0
    adb shell cmd uimode night yes > /dev/null 2>&1
    new_widget
    type_stop 100007
    wait_screen "$MINUTES_VIEW" 15 || true
    shot widget-metro-dark
    check "typed metro stop in Bulgarian" "$MINUTES_VIEW" "$UI"
    check "metro stop has directions" "$ROW" "$UI"
    delete_widgets
    adb shell cmd uimode night no > /dev/null 2>&1
    preferences true en
  fi
}

# Replace the loaded arrivals with a busy stop, so the screenshots don't depend on the hour
busy_stop() { # [number of lines]
  # Android loads the arrivals again after a force stop, so only the process is killed
  kill_app() { adb shell "pid=\$(pidof $PKG) && kill -9 \$pid"; sleep 1; }
  kill_app
  widget_settings > "$WORK_DIR/widget.xml"
  python3 - "$WORK_DIR/widget.xml" "$(adb shell date +%s | tr -d '\r')" "${1:-10}" <<'PY'
import json, sys, time
import xml.etree.ElementTree as xml
from datetime import datetime
from zoneinfo import ZoneInfo
path, now = sys.argv[1], int(sys.argv[2])
lines = [('84', 'bus', [2, 37, 72]), ('4', 'trolley', [3, 23, 42]), ('280', 'bus', [11, 38, 68]),
         ('11', 'trolley', [12, 32, 52]), ('10', 'tram', [14, 28, 45]), ('213', 'bus', [16, 33, 73]),
         ('72', 'bus', [19, 102, 140]), ('306', 'bus', [24, 64]), ('5', 'tram', [26]), ('76', 'bus', [105, 131])]
arrivals = [{'line': line, 'type': kind, 'direction': 'ПОСОКА', 'minutes': m, 'epochMs': (now + m * 60) * 1000,
             'time': datetime.fromtimestamp(now + m * 60, ZoneInfo('Europe/Sofia')).strftime('%H:%M')}
            for line, kind, minutes in lines[:int(sys.argv[3])] for m in minutes]
arrivals.sort(key=lambda arrival: arrival['minutes'])
tree = xml.parse(path)
for item in tree.getroot():
    if item.get('name').startswith('data_'):
        data = json.loads(item.text)
        data['arrivals'] = arrivals
        data['updatedAt'] = now * 1000
        data.pop('message', None)
        item.text = json.dumps(data, ensure_ascii=False)
tree.write(path, encoding='utf-8', xml_declaration=True)
PY
  kill_app
  write_file shared_prefs/arrivals_widget.xml "$WORK_DIR/widget.xml"
}

# Only screenshots: all sizes with all settings for the time
run_widget_sizes() {
  [ "$NETWORK" = 1 ] || return 0
  local setting stop time language night size
  ensure_root
  adb shell appwidget grantbind --package probe.app --user 0
  for setting in '1287 timeRemaining bg no' '1287 timeRemaining en yes' '1287 timeArrival bg no' '1287 timeBoth bg yes' \
      '1287 timeBoth en no' '100007 timeRemaining bg no' '100007 timeBoth bg yes' '100007 timeArrival bg no'; do
    read -r stop time language night <<<"$setting"
    echo "=== Widget sizes: $setting"
    preferences true $language $time
    adb shell cmd uimode night $night > /dev/null 2>&1
    new_widget
    type_stop $stop
    wait_screen 'arrivals_widget_minutes' 15 || true
    check "widget $stop $time" "$([ $time = timeArrival ] && echo "$CLOCK_VIEW" || echo "$MINUTES_VIEW")" "$UI"
    [ "$stop" = 1287 ] && busy_stop
    if [ "$stop" = 1287 ]; then
      resize 280 150; UI=$(screen)
      check "screenshots with a busy stop" 'text="280" resource-id="[^"]*arrivals_widget_line"' "$UI"
    fi
    for size in 110x74 180x74 280x74 350x74 110x150 180x150 280x150 350x150 110x233 180x233 280x233 350x233; do
      resize ${size%x*} ${size#*x}
      shot "size-$stop-$time-$night-$size"
    done
    delete_widgets
  done

  echo "=== Widget with a single line"
  preferences true bg
  adb shell cmd uimode night no > /dev/null 2>&1
  new_widget
  choose_stop 1287
  tap 'text="5" resource-id="[^"]*arrivals_widget_setup_line_number"' 5 0.5; shot setup-line
  tap arrivals_widget_setup_save 5 0.3
  sleep 1
  check "the chosen line is saved" 'line_[0-9]+">5<' "$(widget_settings)"
  check "the type of the chosen line is saved" 'type_[0-9]+">trolley<' "$(widget_settings)"
  wait_screen 'arrivals_widget_refresh' 15 || true
  busy_stop 2
  resize 280 233; UI=$(screen); shot widget-directions
  check "the directions are shown if there is space" "$ROW" "$UI"
  busy_stop
  resize 280 150; UI=$(screen)
  absent "the directions don't take the space of the times" "$ROW"
  delete_widgets
  preferences true en
}

# Only screenshots of the settings of the widget
run_widget_setup() {
  local theme
  adb shell appwidget grantbind --package probe.app --user 0
  for theme in Light Dark; do
    preferences true bg timeRemaining sofbusTheme$theme
    new_widget
    wait_screen "$(setup_number 1287)" 15 || true
    shot setup-$theme-1-favourites
    type_query orlov; shot setup-$theme-2-search
    UI_HINT="$UI" tap "$SETUP_ROW" 5 0.7; shot setup-$theme-3-chosen
    delete_widgets
  done
  favourites
  preferences true bg
  new_widget
  wait_screen 'arrivals_widget_setup_empty' 15 || true
  sleep 1; shot setup-Light-0-empty
  check "setup explains what to do without favourites" 'arrivals_widget_setup_empty' "$UI"
  delete_widgets
  favourites 1287 0012 6824
}

run_real_launcher_widget() {
  if [ "$SDK" -ge 36 ]; then
    # The launchers are different, so this is only for the screenshots
    echo "--- Widget in the real launcher"
    preferences true en
    adb shell input keyevent KEYCODE_HOME
    wait_top 'launcher|Launcher' 8 || true
    wait_screen 'workspace|search_container|Phone|Chrome|Gmail' 10 || true
    sleep 1
    read -r W H <<<"$(adb shell wm size | tail -1 | grep -oE '[0-9]+' | tr '\n' ' ')"
    adb shell input swipe $((W / 2)) $((H * 45 / 100)) $((W / 2)) $((H * 45 / 100)) 1500
    wait_screen 'text="Widgets"' 8 || sleep 1
    shot launcher-1-menu
    UI_HINT="$UI" tap 'text="Widgets"' 5 0.5
    wait_screen 'Софбус 24|Browse|widgets_list|widgetpicker' 8 || sleep 1
    shot launcher-2-widgets
    if grep -q 'text="Browse"' <<<"$UI"; then
      UI_HINT="$UI" tap 'text="Browse"' 1 0.5
      UI=""
    fi
    # Cyrillic "Софбус 24" sorts at the very bottom of the launcher widget list
    if ! grep -q 'Софбус 24' <<<"$UI"; then
      adb shell input swipe $((W / 2)) $((H * 85 / 100)) $((W / 2)) $((H * 20 / 100)) 200; sleep 0.3
      adb shell input swipe $((W / 2)) $((H * 85 / 100)) $((W / 2)) $((H * 20 / 100)) 200; sleep 0.4
      UI=$(screen)
    fi
    for _ in $(seq 1 8); do
      grep -q 'Софбус 24' <<<"$UI" && break
      adb shell input swipe $((W / 2)) $((H * 85 / 100)) $((W / 2)) $((H * 25 / 100)) 250; sleep 0.5
      UI=$(screen)
    done
    # It may be under the tabs at the bottom
    adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 45 / 100)) 300; sleep 0.5
    tap 'Софбус 24' 3 0.5
    adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 55 / 100)) 300; sleep 0.5
    shot launcher-3-application
    UI=$(screen)
    echo "$UI" > device-out/launcher-3.xml
    UI_HINT="$UI" tap 'widget_preview|WidgetImageView|Sofbus 24: Arrivals|Софбус 24: Пристигания' 3 0.5
    shot launcher-4-widget
    UI=$(screen)
    echo "$UI" > device-out/launcher-4.xml
    if UI_HINT="$UI" tap 'text="Add"' 2 0.5; then
      wait_top 'ArrivalsWidgetActivity' 6 || true
      configure
      if [ "$NETWORK" = 1 ]; then
        wait_screen "$MINUTES_VIEW" 15 || true
      else
        wait_screen 'arrivals_widget_stop' 15 || true
      fi
    fi
    # Hide the frame for resizing
    adb shell input keyevent KEYCODE_HOME; sleep 1
    shot home-screen
    UI=$(screen)
    if grep -q arrivals_widget_stop <<<"$UI"; then pass "widget on the home screen"
      # Drag the bottom handle of the frame for resizing, which is shown after a long press
      read -r X1 Y1 X2 Y2 <<<"$(grep -oE '<node [^>]*>' <<<"$UI" | grep 'resource-id="android:id/background"' | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')"
      X=$(((X1 + X2) / 2)); Y=$(((Y1 + Y2) / 2))
      adb shell input swipe $X $Y $X $Y 1200; sleep 1
      shot home-screen-frame
      adb shell input swipe $X $Y2 $X $((Y1 + 60)) 1200; sleep 1
      adb shell input keyevent KEYCODE_HOME; sleep 1
      shot home-screen-low
      UI=$(screen)
      LOW_Y2=$(grep -oE '<node [^>]*>' <<<"$UI" | grep 'resource-id="android:id/background"' | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tail -1)
      if grep -qE "$MINUTES_VIEW" <<<"$UI" && [ "${LOW_Y2:-$Y2}" -lt "$Y2" ]; then pass "low widget on the home screen"
      else echo "SKIP: the widget isn't resized on the home screen"; fi
    else echo "SKIP: the widget can't be added to this launcher automatically"; echo "$UI" > device-out/launcher-5.xml; fi
  fi
  preferences false en
}

run_ui_and_api() {
  echo "=== The UI and the API at the same time"
  stop_app
  # Ensure sofbus24.db exists and its mtime is strictly in the past
  BEFORE=$(adb shell run-as $PKG stat -c %Y databases/sofbus24.db 2>/dev/null | tr -d '\r')
  if ! grep -qE '^[0-9]+$' <<<"$BEFORE"; then
    status '/v1/stops?query=1287' >/dev/null
    stop_app
    sleep 1
    BEFORE=$(adb shell run-as $PKG stat -c %Y databases/sofbus24.db | tr -d '\r')
  fi
  # The start screen is already chosen, so the UI replaces the database immediately
  echo "<map><int name=\"user_choice\" value=\"0\" /></map>" > "$WORK_DIR/home.xml"
  write_file "shared_prefs/home_screen.xml" "$WORK_DIR/home.xml"
  adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION
  adb shell pm grant $PKG android.permission.ACCESS_COARSE_LOCATION
  adb shell am start -W -n $PKG/.HomeScreenSelect > /dev/null &
  # The loop is on the device, because adb is too slow for this
  LOOP=$(adb shell "for i in \$(seq 1 15); do content call --uri $API --method status --arg '/v1/stops?query=1287'; done" 2>&1)
  wait
  check "15 queries during the start" '^15$' "$(grep -c 'count=1' <<<"$LOOP")"
  AFTER=$BEFORE
  for _ in $(seq 1 24); do
    AFTER=$(adb shell run-as $PKG stat -c %Y databases/sofbus24.db | tr -d '\r')
    [ "$BEFORE" != "$AFTER" ] && break
    sleep 0.5
  done
  [ "$BEFORE" != "$AFTER" ] && pass "the UI replaced the database meanwhile" || fail "the UI replaced the database meanwhile" "$BEFORE"
  adb exec-out screencap -p > device-out/launch.png
  check "query after the start" 'count=1' "$(status '/v1/stops?query=1287')"
  check "favourites are kept" '6824' "$(adb exec-out run-as $PKG cat databases/favourites.db > "$WORK_DIR/kept.db"; python3 -c "import sqlite3, sys; print(sqlite3.connect(sys.argv[1]).execute('select id from favourites').fetchall())" "$WORK_DIR/kept.db")"
}

run_app_functions() {
  if [ "$SDK" -ge 36 ]; then
    echo "=== AppFunctions $(adb shell getprop ro.build.version.sdk_full)"
    preferences false en
    # The functions are indexed in the background after the installation
    for _ in $(seq 1 20); do
      RESULT=$(probe function function=findStops query=orlov limit=2)
      grep -q 1287 <<<"$RESULT" && break
      sleep 2
    done
    echo "$RESULT" | cut -c1-1200
    check "assistant: findStops" '1287' "$RESULT"
    check "assistant: getSavedStops respects the switch" 'access_disabled' "$(probe function function=getSavedStops)"
    check "assistant: getArrivals respects the switch" 'access_disabled' "$(probe function function=getArrivals line=76)"
    check "assistant: empty stop is the same as no stop" 'access_disabled' "$(probe function function=getArrivals stop= line=76)"
    [ "$NETWORK" = 1 ] && check "assistant: getArrivals" '"minutes"' "$(probe function function=getArrivals stop=1287)"
    check "assistant: unknown function" 'ERROR' "$(probe function function=nope)"

    FUNCTIONS=$(adb shell cmd app_function list-app-functions --package $PKG 2>&1)
    # The option is not available in 36.1
    grep -q 'Unknown option: --package' <<<"$FUNCTIONS" && FUNCTIONS=$(adb shell cmd app_function list-app-functions 2>&1)
    echo "$FUNCTIONS" > device-out/app-functions.txt
    if grep -q 'No shell command implementation' <<<"$FUNCTIONS"; then
      echo "SKIP: this Android version has no 'cmd app_function', the listing is NOT checked"
    else
      echo "$FUNCTIONS" | head -c 1500; echo
      for name in getArrivals getSavedStops findStops; do check "$name is listed" "#$name" "$FUNCTIONS"; done
      check "the descriptions are listed" 'When is my 76 coming' "$FUNCTIONS"
      run() { adb shell "cmd app_function execute-app-function --package $PKG --function 'bg.znestorov.sofbus24.automation.AutomationFunctionsService#$1' --parameters '$2'" 2>&1; }
      RESULT=$(run findStops '{"query":"orlov","limit":2}'); echo "$RESULT" | head -c 1500; echo
      check "findStops" '1287' "$RESULT"
      check "getSavedStops respects the switch" 'access_disabled' "$(run getSavedStops '{}')"
      check "getArrivals respects the switch" 'access_disabled' "$(run getArrivals '{"line":"76"}')"
      [ "$NETWORK" = 1 ] && check "getArrivals" 'minutes' "$(run getArrivals '{"stop":"1287"}')"
      preferences true en
      check "getSavedStops" '1287' "$(run getSavedStops '{}')"
    fi
  fi
}

# The old emulators are slow to handle a tap
wait_saved_status() {
  local result=""
  for _ in $(seq 1 10); do
    result=$(status /v1/saved)
    grep -q "$1" <<<"$result" && break
    sleep 1
  done
  echo "$result"
}

run_settings_switch() {
  echo "=== The switch in the settings"
  preferences false en
  ensure_root
  adb shell am start -W -n $PKG/.Preferences > /dev/null
  wait_top 'Preferences' 8
  read -r W H <<<"$(adb shell wm size | tail -1 | grep -oE '[0-9]+' | tr '\n' ' ')"
  XY=
  for _ in $(seq 1 6); do
    UI=$(screen)
    XY=$(grep -oE 'text="Share favorite stops"[^>]*bounds="[^"]*"' <<<"$UI" | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')
    [ -n "$XY" ] && break
    adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 20 / 100)) 250; sleep 0.5
  done
  # Wait until the list stops and read the position again
  sleep 2
  XY=$(screen | grep -oE 'text="Share favorite stops"[^>]*bounds="[^"]*"' | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')
  adb exec-out screencap -p > device-out/settings-off.png
  read -r X1 Y1 X2 Y2 <<<"$XY"
  if [ -n "$XY" ]; then
    # A slow emulator may take the scrolling for a tap on the switch
    if grep -q 'status=ok' <<<"$(status /v1/saved)"; then
      echo "NOTE: turned on by the scrolling, turning it off"
      adb shell input tap $(((X1 + X2) / 2)) $(((Y1 + Y2) / 2))
      wait_saved_status status=access_disabled > /dev/null
    fi
    adb shell input tap $(((X1 + X2) / 2)) $(((Y1 + Y2) / 2)); sleep 1
    adb exec-out screencap -p > device-out/settings-on.png
    check "turned on from the settings" 'status=ok' "$(wait_saved_status status=ok)"
    adb shell input tap $(((X1 + X2) / 2)) $(((Y1 + Y2) / 2)); sleep 1
    check "turned off from the settings" 'status=access_disabled' "$(wait_saved_status status=access_disabled)"
  else
    fail "the switch is in the settings" "$UI"
  fi
}

run_screen_off() {
  echo "=== Tasker plugin with the screen off"
  # It is the last one, because the emulator with API 24 hangs after turning on the screen
  preferences true en
  if [ "$SDK" -lt 26 ]; then
    ensure_root
    echo "[api24-diag] autosleep=$(adb shell cat /sys/power/autosleep 2>/dev/null | tr -d '\r')"
    # On API 24 (Linux 3.10 ranchu), emptying /sys/power/wake_lock after KEYCODE_SLEEP triggers
    # kernel autosleep, suspending QEMU/adbd in 15-60s stalls. Holding a kernel wake lock prevents
    # VM suspend while PowerManagerService still puts Android to mWakefulness=Asleep (screen off).
    adb shell 'echo ci_adb > /sys/power/wake_lock' 2>/dev/null || true
  fi
  adb shell input keyevent KEYCODE_SLEEP; sleep 2
  stop_app
  adb shell dumpsys power | grep -E 'mWakefulness='
  FIRED=$(probe fire stop=1287)
  echo "$FIRED" | cut -c1-60
  [ "$NETWORK" = 1 ] && check "plugin, screen off, not running" 'code=-1 .*%status=ok' "$FIRED"
}

init_shard_state() {
  favourites 1287 0012 6824
  # Wait up to 15s for emulator network after cold boot before treating network as offline
  NETWORK=0
  for _ in $(seq 1 15); do
    LIVE=$(probe cursor "uri=$API/v1/arrivals?stop=0012")
    if ! grep -q 'status=network_error' <<<"$LIVE"; then
      NETWORK=1
      break
    fi
    sleep 1
  done
  [ "$NETWORK" = 0 ] && echo "SKIP: the emulator can't reach sofiatraffic.bg, the live results are NOT checked"
}

case "$SHARD" in
  all)
    run_api_core
    run_widget_core
    run_widget_metro_dark
    run_real_launcher_widget
    run_ui_and_api
    run_app_functions
    run_settings_switch
    run_screen_off
    ;;
  api)
    run_api_core
    run_widget_metro_dark
    if [ "$SDK" -lt 36 ]; then
      run_ui_and_api
      run_settings_switch
    fi
    run_screen_off
    ;;
  widget)
    init_shard_state
    run_widget_core
    ;;
  sizes)
    init_shard_state
    run_widget_setup
    run_widget_sizes
    ;;
  launcher)
    init_shard_state
    run_real_launcher_widget
    run_app_functions
    ;;
  ui)
    init_shard_state
    run_widget_metro_dark
    run_ui_and_api
    run_settings_switch
    ;;
  extras)
    init_shard_state
    run_real_launcher_widget
    run_ui_and_api
    run_app_functions
    run_settings_switch
    ;;
  *)
    echo "Unknown SHARD: $SHARD"
    exit 1
    ;;
esac

echo "=== Crashes"
if adb logcat -d | grep -A15 'FATAL EXCEPTION'; then fail "no crashes" "see above"; else pass "no crashes"; fi
echo "Failed checks: $FAILED"
[ "$FAILED" = 0 ]
