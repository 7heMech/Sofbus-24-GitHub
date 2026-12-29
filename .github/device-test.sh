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
trap 'adb logcat -d > "device-out/logcat-${SHARD}.txt"; adb logcat -b all -d > "device-out/logcat-all-${SHARD}.txt"; adb shell dmesg > "device-out/dmesg-${SHARD}.txt" 2>&1; rm -rf "$WORK_DIR"' EXIT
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
  sleep 5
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
    grep -q '<string' <<<"$(widget_settings)" || break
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

install_apk() {
  timeout 25 "$ADB" install -r "$1" || { sleep 2; adb install -r "$1"; } || exit 1
}

install_apk "$APP_APK"
install_apk "$PROBE_APK"
adb logcat -P ''
adb logcat -G 16M
adb logcat -c

# ==============================================================================
# Section runners (composable into shards)
# ==============================================================================

# The database of the application doesn't exist yet
run_widget_first() {
  echo "=== The application has never been opened"
  preferences true bg
  adb shell appwidget grantbind --package probe.app --user 0
  new_widget
  check "widget settings are opened the first time" 'ArrivalsWidgetActivity' "$TOP"
  wait_screen 'arrivals_widget_setup_empty' 15 || true
  type_query orlov; shot first-search
  check "stops are found the first time" "$(setup_number 1288)" "$UI"
  UI_HINT="$UI" tap "$(setup_number 1287)" 5 0.7
  adb shell 'settings put system accelerometer_rotation 0; settings put system user_rotation 1'; sleep 3
  wait_screen 'arrivals_widget_setup_change' 8; shot first-rotated
  check "the chosen stop is kept after a rotation" 'text="ПЛ. ОРЛОВ МОСТ"[^>]*setup_station_name' "$UI"
  adb shell settings put system user_rotation 0; sleep 3
  tap arrivals_widget_setup_save 5 0.3
  wait_screen 'arrivals_widget_refresh' 15 || true; shot first-widget
  check "the first widget shows the stop" 'text="ПЛ. ОРЛОВ МОСТ"' "$UI"
  [ "$NETWORK" = 1 ] && check "the first widget shows the minutes" "$MINUTES_VIEW" "$UI"

  local id=$(widget_settings | grep -oE 'string name="[0-9]+"' | grep -oE '[0-9]+' | head -1)
  adb shell am start -W -n $PKG/bg.znestorov.sofbus24.widget.ArrivalsWidgetActivity --ei appWidgetId $id > /dev/null
  wait_screen 'arrivals_widget_setup_save' 8; shot first-again
  check "the settings of a widget are opened again" 'text="ПЛ. ОРЛОВ МОСТ"[^>]*setup_station_name' "$UI"
  check "they can be saved" 'text="Запази"[^>]*setup_save' "$UI"
  delete_widgets
}

run_widget_core() {
  echo "=== Widget"
  preferences true en
  adb shell appwidget grantbind --package probe.app --user 0
  adb shell am start -W -f 0x10008000 -n probe.app/.WidgetHost > /dev/null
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
  check "widget settings are saved" 'number&quot;:&quot;1287&quot;' "$(widget_settings)"
  check "widget shows the stop" 'text="PL. ORLOV MOST"' "$UI"
  check "widget shows the number of the stop" 'text="1287" resource-id="[^"]*arrivals_widget_station_number"' "$UI"
  if [ "$NETWORK" = 1 ]; then
    check "widget shows the minutes" "$MINUTES_VIEW" "$UI"
    check "widget shows the later vehicles" "$LATER_VIEW" "$UI"
    absent "widget doesn't show the times by default" "$TIME_VIEW"
    resize 280 74; UI=$(screen); shot widget-low
    check "low widget shows the minutes" "$MINUTES_VIEW" "$UI"
    check "low widget shows the stop" 'text="PL. ORLOV MOST"' "$UI"
    resize 110 74; UI=$(screen); shot widget-smallest
    check "smallest widget shows the minutes" "$MINUTES_VIEW" "$UI"
    absent "smallest widget has no title" 'arrivals_widget_station'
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
  UI_HINT="$UI" tap 'arrivals_widget_station"' 5 0.3
  wait_top 'VirtualBoardsTime' 10
  check "widget opens the arrivals" 'VirtualBoardsTime' "$TOP"
  if [ "$NETWORK" = 1 ]; then
    wait_screen 'resource-id="[^"]*vb_time_item[^"]*"|vb_list_empty_text' 15
    check "the arrivals are loaded there" 'text="[^"]*⮕ [^"]*"' "$UI"
  fi
  shot widget-tapped
  delete_widgets
  if grep -q '<string' <<<"$(widget_settings)"; then fail "settings of a deleted widget" "$(widget_settings)"; else pass "settings of a deleted widget"; fi
}

# What a real launcher does: several widgets, rotation, dark mode and another language
run_widget_launcher_events() {
  [ "$NETWORK" = 1 ] || return 0
  echo "=== Two widgets, rotation, dark mode and language"
  local tile='text="[0-9]+&#10;[0-9]+" resource-id="[^"]*arrivals_widget_later"'
  local again='am start -f 0x20000000 -n probe.app/.WidgetHost --ez again true'
  preferences true en
  adb shell cmd uimode night no > /dev/null 2>&1
  new_widget; type_stop 1287
  wait_screen "$MINUTES_VIEW" 15 || true
  UI_HINT="$UI" tap 'arrivals_widget_station"' 5 0.3
  wait_screen 'ORLOV MOST \(1287\)' 15; shot event-first-widget
  check "the first widget opens its stop" 'ORLOV MOST \(1287\)' "$UI"
  absent "the time is not null" 'text="[^"]*null'
  new_widget; type_stop 2327
  wait_screen 'arrivals_widget_refresh' 15 || true
  UI_HINT="$UI" tap 'arrivals_widget_station"' 5 0.3
  wait_screen '\(2327\)' 15; shot event-second-widget
  check "the second widget opens its stop" '\(2327\)' "$UI"
  delete_widgets

  new_widget; type_stop 1287
  wait_screen "$MINUTES_VIEW" 15 || true
  adb shell 'am start -f 0x20000000 -n probe.app/.WidgetHost --ei w 280 --ei h 233 --ei lw 350 --ei lh 74' > /dev/null; sleep 1
  adb shell 'settings put system accelerometer_rotation 0; settings put system user_rotation 1'; sleep 3
  tap 'arrivals_widget_refresh' 5 4
  UI=$(screen); shot event-landscape
  check "the low widget is used in landscape" "$MINUTES_VIEW" "$UI"
  absent "the high widget isn't used in landscape" "$tile"
  adb shell settings put system user_rotation 0; sleep 3
  adb shell "$again" > /dev/null; sleep 1
  UI=$(screen); shot event-portrait
  # At night there is only one line with two vehicles, so the tile has only one more number
  if grep -qE "$tile" <<<"$UI" || [ "$(grep -oE 'resource-id="[^"]*arrivals_widget_line"' <<<"$UI" | wc -l)" != 1 ]; then
    check "the high widget is used in portrait after an update in landscape" "$tile" "$UI"
  else
    check "the high widget is used in portrait after an update in landscape (night)" 'text="[0-9]+" resource-id="[^"]*arrivals_widget_later"' "$UI"
  fi

  adb shell cmd uimode night yes > /dev/null 2>&1; sleep 2
  adb shell "$again" > /dev/null; sleep 1; shot event-dark
  adb shell cmd uimode night no > /dev/null 2>&1; sleep 1
  adb shell "$again" > /dev/null; sleep 1

  ensure_root
  adb shell am start -W -n $PKG/.Preferences > /dev/null
  wait_top 'Preferences' 8
  tap 'text="Language"' 5 0.5
  tap 'text="Български"' 5 0.5
  adb shell am start -f 0x20000000 -n probe.app/.WidgetHost > /dev/null
  wait_screen 'text="ПЛ. ОРЛОВ МОСТ"' 15; shot event-language
  check "the widget is in the new language" 'text="ПЛ. ОРЛОВ МОСТ"' "$UI"
  delete_widgets
  preferences true en
}

# Does the process of the application survive when a setting is changed?
run_widget_prefs() {
  local i pid choices=('Time of arrival' 'Both times' 'Remaining time')
  preferences true en
  adb shell appwidget grantbind --package probe.app --user 0
  ensure_root
  adb shell free -m
  new_widget; type_stop 1287
  wait_screen "$MINUTES_VIEW" 15 || true
  UI_HINT="$UI" tap 'arrivals_widget_station"' 5 0.3
  wait_screen 'ORLOV MOST \(1287\)' 15
  # The control: the same without a widget
  [ "$SHARD" = prefs-control ] && delete_widgets
  for i in $(seq 0 11); do
    pid=$(adb shell pidof $PKG | tr -d '\r')
    choose_time "${choices[$((i % 3))]}"
    sleep 1
    check "change $i: the process $pid is still running" "^$pid\$" "$(adb shell pidof $PKG | tr -d '\r')"
    adb shell cat /proc/meminfo | grep -E 'MemFree|MemAvailable' | tr '\n' ' '; echo
  done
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
busy_stop() { # [number of lines] [minutes since the last check] [chosen bus line]
  # Android loads the arrivals again after a force stop, so only the process is killed
  kill_app() { adb shell "pid=\$(pidof $PKG) && kill -9 \$pid"; sleep 1; }
  kill_app
  widget_settings > "$WORK_DIR/widget.xml"
  python3 - "$WORK_DIR/widget.xml" "$(adb shell date +%s | tr -d '\r')" "${1:-10}" "${2:-0}" "${3:-}" <<'PY'
import json, sys, time
import xml.etree.ElementTree as xml
path, now = sys.argv[1], int(sys.argv[2])
lines = [('84', 'BUS', [2, 37, 72]), ('4', 'TROLLEY', [3, 23, 42]), ('280', 'BUS', [11, 38, 68]),
         ('11', 'TROLLEY', [12, 32, 52]), ('10', 'TRAM', [14, 28, 45]), ('213', 'BUS', [16, 33, 73]),
         ('72', 'BUS', [19, 102, 140]), ('306', 'BUS', [24, 64]), ('5', 'TRAM', [26]), ('76', 'BUS', [105, 131])]
arrivals = [{'line': line, 'type': kind, 'direction': 'ПОСОКА', 'time': (now // 60 + m) * 60000}
            for line, kind, minutes in lines[:int(sys.argv[3])] for m in minutes]
arrivals = [arrival for arrival in arrivals if sys.argv[5] in ('', arrival['line'])]
arrivals.sort(key=lambda arrival: arrival['time'])
tree = xml.parse(path)
for item in tree.getroot():
    if item.text:
        data = json.loads(item.text)
        data['arrivals'] = arrivals
        data['updatedAt'] = now * 1000
        data['checkedAt'] = (now - int(sys.argv[4]) * 60) * 1000
        data.pop('message', None)
        if sys.argv[5]:
            data['line'], data['lineType'] = sys.argv[5], 'BUS'
        item.text = json.dumps(data, ensure_ascii=False)
tree.write(path, encoding='utf-8', xml_declaration=True)
PY
  kill_app
  write_file shared_prefs/arrivals_widget.xml "$WORK_DIR/widget.xml"
}

# The quotes are escaped only by the application
checked_at() { widget_settings | grep -oE 'checkedAt(&quot;|"): ?[0-9]+' | grep -oE '[0-9]+$' || echo unknown; }
minutes_of() { # line
  python3 -c 'import re, sys
nodes = re.findall(r"<node [^>]*>", sys.argv[1])
start = next((i for i, n in enumerate(nodes) if "text=\"%s\"" % sys.argv[2] in n and "arrivals_widget_line" in n), len(nodes))
print(next((re.search(r"text=\"(\d*)\"", n).group(1) for n in nodes[start:] if "arrivals_widget_minutes" in n), "?"))' "$(screen)" "$1"
}
wait_load() { # the old time of the check, seconds
  local start=$SECONDS
  while [ $((SECONDS - start)) -lt "$2" ]; do
    [ "$(checked_at)" -gt "$1" ] 2>/dev/null && { WAITED=$((SECONDS - start)); return 0; }
    sleep 3
  done
  WAITED=$2; return 1
}
start_busy_widget() {
  ensure_root
  preferences true en
  adb shell appwidget grantbind --package probe.app --user 0
  adb shell 'settings put system screen_off_timeout 1800000; svc power stayon true'
  adb shell am start -W -f 0x10008000 -n probe.app/.WidgetHost > /dev/null
  new_widget; type_stop 1287
  wait_screen 'arrivals_widget_refresh' 15 || true
  sleep 3
}

# Does the widget count down without internet and load only the old arrivals?
run_tick_on() {
  local before after check pid cpu
  start_busy_widget
  # All lines are loaded at most once in 2 minutes, so nothing is loaded during the test
  busy_stop 10 0
  resize 280 150; resize 280 233
  check=$(checked_at); check "the time of the last check is known" '^[0-9]{13}$' "$check"; before=$(minutes_of 280); shot tick-1
  pid=$(adb shell pidof $PKG | tr -d '\r'); cpu=$(adb shell cat /proc/$pid/stat 2>/dev/null | awk '{print $14 + $15}')
  check "the sample arrivals are shown" '^(10|11)$' "$before"
  # The timer may be a minute late, so it is possible that the minutes are the same after 75 seconds
  sleep 75
  for _ in $(seq 1 12); do after=$(minutes_of 280); [ "$after" != "$before" ] && break; sleep 4; done; shot tick-2
  check "the minutes are counted down: $before -> $after" '^[1-3]$' "$((${before/\?/0} - ${after/\?/0}))"
  check "they are counted down without a request" "^$check\$" "$(checked_at)"
  echo "INFO: process $pid -> $(adb shell pidof $PKG | tr -d '\r'), CPU $cpu -> $(adb shell cat /proc/$pid/stat 2>/dev/null | awk '{print $14 + $15}') hundredths of a second"

  busy_stop 10 6
  check=$(checked_at)
  if wait_load "$check" 130; then pass "the old arrivals are loaded after $WAITED seconds"; else fail "the old arrivals are loaded" "$check $(checked_at)"; fi
  shot tick-3

  busy_stop 10 -9
  check=$(checked_at); resize 280 150; resize 280 233; sleep 8
  if [ "$(checked_at)" -lt "$check" ]; then pass "the arrivals are loaded after the clock is moved back"; else fail "the arrivals are loaded after the clock is moved back" "$check $(checked_at)"; fi
  if [ "$SDK" -ge 28 ]; then
    adb shell am set-standby-bucket $PKG rare
    echo "INFO: standby bucket after 'rare': $(adb shell am get-standby-bucket $PKG | tr -d '\r')"
  fi
  delete_widgets
}

# How long is the real time between two updates when the chosen line comes soon?
run_tick_fast() {
  local i check drawn loaded
  start_busy_widget
  for i in 1 2 3 4 5; do
    busy_stop 10 0 84
    check=$(checked_at)
    resize 280 150
    [ "$i" = 1 ] && shot tick-fast
    # The last drawing starts the timer
    drawn=$(adb shell date +%s | tr -d '\r'); resize 280 233
    if wait_load "$check" 75; then
      loaded=$(checked_at); pass "chosen line, update $i: $((loaded / 1000 - drawn)) seconds after the previous drawing"
    else fail "chosen line, update $i" "$check $(checked_at)"; fi
  done
  adb shell dumpsys alarm | grep -A6 'widget.TICK' | head -20
  delete_widgets
}

# Nothing should be loaded while the screen is off
run_tick_off() {
  local check
  start_busy_widget
  # The emulator with Android 7.0 may go to a deep sleep together with adb, so keep only its CPU on
  [ "$SDK" -gt 25 ] || adb shell 'echo tick_off > /sys/power/wake_lock; cat /sys/power/wake_lock'
  adb shell svc power stayon false
  adb shell input keyevent 223; sleep 2
  busy_stop 10 6
  check=$(checked_at)
  sleep 150
  check "the screen is off" 'mWakefulness=(Asleep|Dozing)' "$(adb shell dumpsys power | grep mWakefulness=)"
  check "nothing is loaded while the screen is off" "^$check\$" "$(checked_at)"
  adb shell input keyevent 224; adb shell wm dismiss-keyguard
  if wait_load "$check" 130; then pass "the arrivals are loaded $WAITED seconds after the screen is turned on"; else fail "the arrivals are loaded after the screen is turned on" "$check $(checked_at)"; fi
  shot tick-screen-on

  # The last timer of a deleted widget comes while the screen is off
  ticks() { adb shell dumpsys alarm | grep -c 'tag=.*widget.TICK'; }
  check "the widget has a timer" '^[1-9]' "$(ticks)"
  delete_widgets
  # Android delays the timers while the screen is off, so check what is left after it is on again
  adb shell input keyevent 223; sleep 75
  check "the screen is off after the deletion" 'mWakefulness=(Asleep|Dozing)' "$(adb shell dumpsys power | grep mWakefulness=)"
  adb shell input keyevent 224
  for _ in $(seq 1 25); do [ "$(ticks)" = 0 ] && break; sleep 3; done
  check "a deleted widget has no timer" '^0$' "$(ticks)"
}
# Does adb answer while the screen is off, if there is no widget at all?
run_tick_control() {
  local i start
  ensure_root
  adb shell svc power stayon false
  adb shell input keyevent 223
  for i in $(seq 1 15); do
    sleep 10; start=$(date +%s%3N)
    adb shell true && echo "INFO: adb answers after $(($(date +%s%3N) - start)) ms" || echo "INFO: adb does not answer for $(($(date +%s%3N) - start)) ms"
  done
  adb shell input keyevent 224
  start=$(date +%s%3N); adb shell true || true
  echo "INFO: after the screen is on adb answers after $(($(date +%s%3N) - start)) ms"
}
# The site answers after more than 12 seconds. Android 15+ stops the internet of an application 5
# seconds after the end of its broadcast, and then the widget shows an error or waits for its timer
run_tick_late() {
  local check start blocked
  start_busy_widget
  for blocked in 13 18; do
    busy_stop 10 0; resize 280 150; resize 280 233
    check=$(checked_at)
    check "the sample arrivals are shown" 'text="280"' "$(screen)"
    adb shell 'iptables -I OUTPUT -p tcp --dport 443 -j DROP; ip6tables -I OUTPUT -p tcp --dport 443 -j DROP'
    tap 'arrivals_widget_refresh' 5 0; start=$SECONDS
    sleep $blocked
    check "nothing is loaded for $blocked seconds" "^$check\$" "$(checked_at)"
    adb shell 'iptables -D OUTPUT -p tcp --dport 443 -j DROP; ip6tables -D OUTPUT -p tcp --dport 443 -j DROP'
    wait_load "$check" 40 || true
    # Every address of the site is tried for 10 seconds, so the answer may be a little later
    check "the site is blocked for $blocked seconds, the answer is after $((SECONDS - start))" '^yes$' \
      "$([ $((SECONDS - start)) -le $((blocked + 11)) ] && echo yes || echo no)"
    UI=$(screen); shot "tick-late-$blocked"
    check "the arrivals of a slow site are shown" 'resource-id="[^"]*arrivals_widget_minutes"' "$UI"
    absent "a slow site is not an error" 'resource-id="[^"]*arrivals_widget_text"'
  done
  delete_widgets
}
# How often is a site that does not answer asked for the chosen line?
run_tick_slow() {
  local check now start count=0
  start_busy_widget
  busy_stop 10 0 84
  adb shell 'iptables -I OUTPUT -p tcp --dport 443 -j DROP; ip6tables -I OUTPUT -p tcp --dport 443 -j DROP'
  check "the site is blocked" 'DROP.*(443|https)' "$(adb shell iptables -L OUTPUT)"
  check=$(checked_at); start=$SECONDS
  resize 280 150; resize 280 233
  while [ $((SECONDS - start)) -lt 210 ]; do
    now=$(checked_at)
    if [ "$now" != "$check" ]; then count=$((count + 1)); check=$now; echo "INFO: no answer after $((SECONDS - start)) seconds"; fi
    sleep 3
  done
  shot tick-slow
  # One try takes more than a minute, because the site has a few addresses
  check "a site that does not answer is not asked often" '^[0-3]$' "$count"
  check "the old arrivals are still shown" 'text="84"' "$(screen)"
  adb shell 'iptables -D OUTPUT -p tcp --dport 443 -j DROP; ip6tables -D OUTPUT -p tcp --dport 443 -j DROP'
  if wait_load "$check" 130; then pass "the site is asked $WAITED seconds after it works again"; else fail "the site is asked after it works again" "$check $(checked_at)"; fi
  delete_widgets
}

# Only screenshots: all sizes with all settings for the time
run_widget_sizes() {
  [ "$NETWORK" = 1 ] || return 0
  local setting stop time language night size
  ensure_root
  adb shell appwidget grantbind --package probe.app --user 0
  local settings=('1287 timeRemaining bg no' '1287 timeRemaining en yes' '1287 timeArrival bg no' '1287 timeBoth bg yes'
      '1287 timeBoth en no' '100007 timeRemaining bg no' '100007 timeBoth bg yes' '100007 timeArrival bg no')
  [ "$SHARD" = sizes-1 ] && settings=("${settings[@]:0:3}")
  [ "$SHARD" = sizes-2 ] && settings=("${settings[@]:3}")
  for setting in "${settings[@]}"; do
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
  [ "$SHARD" = sizes-1 ] && return 0

  echo "=== Widget with a single line"
  preferences true bg
  adb shell cmd uimode night no > /dev/null 2>&1
  new_widget
  choose_stop 1287
  tap 'text="5" resource-id="[^"]*arrivals_widget_setup_line_number"' 5 0.5; shot setup-line
  tap arrivals_widget_setup_save 5 0.3
  sleep 1
  check "the chosen line is saved" '&quot;line&quot;:&quot;5&quot;' "$(widget_settings)"
  check "the type of the chosen line is saved" '&quot;lineType&quot;:&quot;TROLLEY&quot;' "$(widget_settings)"
  wait_screen 'arrivals_widget_refresh' 15 || true
  busy_stop 2
  # The widget is drawn again only if the size is changed
  resize 280 150; resize 280 233; UI=$(screen); shot widget-directions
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
        wait_screen 'arrivals_widget_station' 15 || true
      fi
    fi
    # Hide the frame for resizing
    adb shell input keyevent KEYCODE_HOME; sleep 1
    shot home-screen
    UI=$(screen)
    if grep -q arrivals_widget_station <<<"$UI"; then pass "widget on the home screen"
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

# Android 7.0 ended the process here while it compiled Map.computeIfAbsent()
run_trigger() {
  local step
  preferences true en
  adb shell appwidget grantbind --package probe.app --user 0
  ensure_root
  new_widget
  wait_screen "$(setup_number 1287)" 15
  type_query orlov; tap arrivals_widget_setup_clear 5 0.5
  type_query 99999; tap arrivals_widget_setup_clear 5 0.5
  wait_screen "$(setup_number 6824)" 8
  configure; wait_screen "$MINUTES_VIEW" 15
  local pid=$(adb shell pidof $PKG | tr -d '\r')
  for step in $(seq 1 15); do resize 280 74; resize 110 74; resize 280 233; sleep 1; done
  check "the process $pid is still running after 45 changes of the size" "^$pid\$" "$(adb shell pidof $PKG | tr -d '\r')"
}

init_shard_state() {
  NETWORK=0
  [ "$(curl -s -m 20 -o /dev/null -w '%{http_code}' https://www.sofiatraffic.bg/bg/get-envs)" = 200 ] && NETWORK=1
  [ "$NETWORK" = 0 ] && echo "SKIP: the runner can't reach sofiatraffic.bg, the live results are NOT checked"
}

init_shard_state
REACHED_END=0
# An error in bash ends the whole block, so it should not look like a success
{ case "$SHARD" in
  widget)
    run_widget_first
    favourites 1287 0012 6824
    run_widget_core
    run_widget_launcher_events
    run_widget_metro_dark
    ;;
  # The two independent halves of "widget"
  widget-core)
    run_widget_first
    favourites 1287 0012 6824
    run_widget_core
    ;;
  widget-events)
    favourites 1287 0012 6824
    adb shell appwidget grantbind --package probe.app --user 0
    adb shell am start -W -f 0x10008000 -n probe.app/.WidgetHost > /dev/null
    run_widget_launcher_events
    run_widget_metro_dark
    ;;
  tick-on|tick-off|tick-control|tick-fast|tick-slow|tick-late)
    favourites 1287 0012 6824
    [ "$NETWORK" = 0 ] || "run_${SHARD/-/_}"
    ;;
  trigger*)
    favourites 1287 0012 6824
    run_trigger
    ;;
  prefs|prefs-control)
    run_widget_prefs
    ;;
  sizes-1)
    favourites 1287 0012 6824
    run_widget_setup
    run_widget_sizes
    ;;
  sizes-2)
    favourites 1287 0012 6824
    run_widget_sizes
    ;;
  extras)
    favourites 1287 0012 6824
    run_real_launcher_widget
    ;;
esac; REACHED_END=1; }
[ "$REACHED_END" = 1 ] || fail "the test reached its end"

CRASHES=$(adb logcat -d | grep -A12 'FATAL EXCEPTION' | grep -A12 "Process: $PKG")
[ -z "$CRASHES" ] && pass "no crashes" || fail "no crashes" "$CRASHES"
ANRS=$(adb logcat -b all -d | grep -E "am_anr.*$PKG.*Broadcast")
[ -z "$ANRS" ] && pass "no broadcasts that are too slow" || fail "no broadcasts that are too slow" "$ANRS"
SIGNALS=$(adb logcat -b all -d | grep -E 'Zygote *: Process [0-9]+ exited due to signal \((11|6|7|4)\)')
[ -z "$SIGNALS" ] && pass "no native crashes" || fail "no native crashes" "$SIGNALS"
echo "failed: $FAILED"
exit $((FAILED > 0))
