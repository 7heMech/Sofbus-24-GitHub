#!/usr/bin/env bash
# Runs on a CI emulator with the debug APK in ./apk. Temporary, drop before a PR.
set -uo pipefail
mkdir -p device-out
trap 'adb logcat -d > device-out/logcat.txt' EXIT

# Nothing should be able to hang the whole job
ADB=$(command -v adb)
adb() { timeout 60 "$ADB" "$@"; }

PKG=bg.znestorov.sofbus24.main
API=content://$PKG.api
SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
FAILED=0

pass() { echo "PASS: $1"; }
fail() { echo "FAIL: $1"; echo "      got: ${2:0:600}"; FAILED=$((FAILED + 1)); }
# check NAME REGEX TEXT
check() { if grep -qE -- "$2" <<<"$3"; then pass "$1"; else fail "$1 (expected /$2/)" "$3"; fi; }
query() { adb shell "content query --uri '$API$1' ${2:-}" 2>&1 | tr -d '\r'; }
status() { adb shell "content call --uri $API --method status --arg '$1'" 2>&1 | tr -d '\r'; }
stop_app() { adb shell am force-stop $PKG; }
# The files are written as the application, while it is stopped
write_file() { adb shell "run-as $PKG sh -c 'mkdir -p $(dirname "$1") && cat > $1'" < "$2"; }

preferences() { # allowed language
  stop_app
  cat > prefs.xml <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="automationSavedStops" value="$1" />
    <string name="appLanguage">$2</string>
</map>
XML
  write_file shared_prefs/${PKG}_preferences.xml prefs.xml
}

favourites() { # stop numbers
  stop_app
  rm -f favourites.db
  python3 - "$@" <<'PY'
import sqlite3, sys
db = sqlite3.connect('favourites.db')
db.execute('CREATE TABLE favourites (id INTEGER PRIMARY KEY, name TEXT NOT NULL, latitude TEXT NOT NULL, longitude TEXT NOT NULL, codeo TEXT NOT NULL, date_added TEXT NOT NULL, date_last_access TEXT NOT NULL, usage_count INTEGER NOT NULL, position INTEGER NOT NULL)')
for i, stop in enumerate(sys.argv[1:]):
    db.execute('INSERT INTO favourites VALUES (?,?,?,?,?,?,?,?,?)', (int(stop), 'ЛЮБИМА %s' % stop, '42.7', '23.3', '', '', '', 0, i + 1))
db.execute('PRAGMA user_version = 3')
db.commit()
PY
  adb shell "run-as $PKG rm -f databases/favourites.db-journal databases/favourites.db-wal databases/favourites.db-shm"
  write_file databases/favourites.db favourites.db
}

echo "sofiatraffic.bg from the runner:"
curl -s -m 20 -o /dev/null -w '%{http_code} %{time_total}s\n' https://www.sofiatraffic.bg/bg/get-envs

# Another application that uses the API (see .github/probe)
SDK_DIR=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
TOOLS=$(ls -d "$SDK_DIR"/build-tools/* | sort -V | tail -1)
# 37 is not used, because its layout of the platforms is different
JAR=$(ls -d "$SDK_DIR"/platforms/android-36*/android.jar | sort -V | tail -1)
mkdir -p probe-out/classes
javac -nowarn -source 8 -target 8 -cp "$JAR" -d probe-out/classes .github/probe/*.java 2>&1 | grep -v warning
"$TOOLS/d8" --min-api 24 --lib "$JAR" --output probe-out $(find probe-out/classes -name '*.class')
"$TOOLS/aapt2" link -o probe-out/probe.apk -I "$JAR" --manifest .github/probe/AndroidManifest.xml
(cd probe-out && zip -q probe.apk classes.dex)
keytool -genkeypair -keystore probe-out/key -storepass android -alias a -keyalg RSA -dname CN=probe 2>/dev/null
"$TOOLS/zipalign" -f 4 probe-out/probe.apk probe-out/aligned.apk
"$TOOLS/apksigner" sign --ks probe-out/key --ks-pass pass:android probe-out/aligned.apk
probe() { local args=; for arg in "${@:2}"; do args="$args -e ${arg%%=*} '${arg#*=}'"; done
  adb shell "am instrument -w -e mode $1 $args probe.app/probe.app.Probe" 2>&1 | tr -d '\r' | sed -n 's/^INSTRUMENTATION_RESULT: probe=//p;/^INSTRUMENTATION_[FA]/p'; }

adb install -r apk/*.apk || exit 1
adb install -r probe-out/aligned.apk || exit 1
adb logcat -c

echo "=== The application has never been opened"
check "find stops" 'stop=1287, stop_name=ПЛ. ОРЛОВ МОСТ, type=[a-z,]+, lat=42\.[0-9]+, lon=23\.' "$(query '/v1/stops?query=орлов')"
check "find stops in Latin" 'stop=1287' "$(query '/v1/stops?query=orlov')"
check "exact number is first" 'Row: 0 stop=0012' "$(query '/v1/stops?query=12')"
check "find metro only" 'Row: 0 stop=100308.*type=metro' "$(query '/v1/stops?query=орлов&type=metro')"
check "limit" 'count=2' "$(status '/v1/stops?query=орлов&limit=2')"
check "nothing found" 'status=stop_not_found' "$(status '/v1/stops?query=qqqq')"
check "SQL is not injected" 'status=stop_not_found' "$(status '/v1/stops?query=%27%20OR%201=1%20--')"

echo "=== Privacy (the default is off)"
for path in /v1/saved /v1/arrivals '/v1/arrivals?line=76'; do
  check "$path is disabled" 'status=access_disabled' "$(status "$path")"
  check "$path has no rows" 'No result found' "$(query "$path")"
done
check "the message names the switch" 'message=.*„Споделяне на любимите“' "$(status /v1/saved)"

PROBE=$(probe cursor uri=$API/v1/arrivals)
check "extras of the cursor in another application" 'status=access_disabled message=Достъпът .* count=0' "$PROBE"

echo "=== Bad input"
check "stop=abc" 'status=bad_request' "$(status '/v1/arrivals?stop=abc')"
check "stop is empty" 'status=bad_request' "$(status '/v1/arrivals?stop=')"
check "line=%line1" 'status=bad_request' "$(status '/v1/arrivals?stop=0012&line=%25line1')"
check "type=ship" 'status=bad_request' "$(status '/v1/arrivals?stop=0012&type=ship')"
check "limit=0" 'status=bad_request' "$(status '/v1/arrivals?stop=0012&limit=0')"
check "unknown parameter" 'status=bad_request' "$(status '/v1/arrivals?stop=0012&lines=76')"
check "unknown path" 'status=bad_request' "$(status '/v2/x')"
check "missing query" 'status=bad_request' "$(status '/v1/stops')"
check "unknown column" 'No result found' "$(query '/v1/stops?query=орлов' '--projection nope')"
check "unknown stop" 'status=stop_not_found' "$(status '/v1/arrivals?stop=9999')"
check "delete" 'read only' "$(adb shell "content delete --uri $API/v1/saved" 2>&1)"

echo "=== Live arrivals"
LIVE=$(status '/v1/arrivals?stop=0012')
echo "$LIVE"
if grep -q 'status=network_error' <<<"$LIVE"; then
  echo "SKIP: the emulator can't reach sofiatraffic.bg, the live results are NOT checked"
  NETWORK=0
else
  NETWORK=1
  check "status of a stop" 'status=(ok|no_arrivals)' "$LIVE"
  query '/v1/arrivals?stop=1287&limit=5'
  check "types of the columns" 'status=ok .*minutes:1 time:3 epoch_ms:1 text:3' "$(probe cursor "uri=$API/v1/arrivals?stop=1287")"
  check "arrivals" 'Row: 0 stop=1287, stop_name=ПЛ. ОРЛОВ МОСТ, line=[^,]+, type=(bus|tram|trolley), direction=.+, minutes=[0-9]+, time=[0-9]{2}:[0-9]{2}, epoch_ms=[0-9]{13}, text=.+\.$' "$(query '/v1/arrivals?stop=1287')"
  MINUTES=$(query '/v1/arrivals?stop=1287' '--projection minutes' | grep -oE '[0-9]+$')
  [ "$MINUTES" = "$(sort -n <<<"$MINUTES")" ] && pass "sorted by minutes" || fail "sorted by minutes" "$MINUTES"
  LINE=$(query '/v1/arrivals?stop=1287&limit=1' '--projection line' | sed 's/.*line=//')
  check "one line ($LINE)" "^0*$(query "/v1/arrivals?stop=1287&line=$LINE" '--projection line' | grep -vc "line=$LINE\$")$" "0"
  check "metro" 'type=metro' "$(query '/v1/arrivals?stop=100007')"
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
if [ $NETWORK = 1 ]; then
  check "arrivals at saved stops" 'status=ok' "$(status /v1/arrivals)"
  query '/v1/arrivals?limit=5'
  check "line at saved stops" 'status=(ok|no_arrivals)' "$(status '/v1/arrivals?line=6&type=tram')"
fi
# "svc wifi" needs root on the older versions
[ "$SDK" -lt 26 ] && { adb root > /dev/null; sleep 4; "$ADB" wait-for-device; }
adb shell svc wifi disable; adb shell svc data disable
for i in $(seq 1 15); do adb shell dumpsys connectivity | grep -q 'Active default network: none' && break; sleep 2; done
stop_app
check "no network" 'status=network_error' "$(status '/v1/arrivals?stop=0012')"
check "no network at saved stops" 'status=network_error' "$(status /v1/arrivals)"
adb shell svc wifi enable; adb shell svc data enable
for i in $(seq 1 15); do grep -q network_error <<<"$(status '/v1/arrivals?stop=0012')" || break; sleep 3; done
preferences true en
check "English message" 'message=There is no stop' "$(status '/v1/arrivals?stop=9999')"
check "English stop names" 'stop_name=PL\. ORLOV MOST' "$(query '/v1/stops?query=1287')"

echo "=== Tasker plugin"
check "edit activity" "$PKG/bg.znestorov.sofbus24.automation.AutomationPluginActivity" \
  "$(adb shell cmd package query-activities --brief -a com.twofortyfouram.locale.intent.action.EDIT_SETTING 2>&1)"
check "fire receiver" "AutomationPluginReceiver" "$(adb shell dumpsys package $PKG | grep -A2 FIRE_SETTING)"
if [ $NETWORK = 1 ]; then
  VARIABLES=$(probe fire stop=1287)
  echo "$VARIABLES" | cut -c1-1200
  check "plugin variables" 'code=-1 .*%count=[0-9]+ .*%line1=[^ ]+ .*%minutes1=[0-9]+ .*%status=ok .*%stop1=1287 .*%text=.*\..*%time1=[0-9:]{5}' "$VARIABLES"
fi
check "plugin error" 'code=2 .*%errmsg=There is no stop.*%status=stop_not_found' "$(probe fire stop=9999)"
check "plugin with an unknown variable" 'code=2 .*%status=bad_request' "$(probe fire stop=0012 line=%line1)"
preferences false en
check "plugin respects the switch" 'code=2 .*%errmsg=The access.*%status=access_disabled' "$(probe fire line=76)"
adb shell am start -W -n $PKG/bg.znestorov.sofbus24.automation.AutomationPluginActivity -a com.twofortyfouram.locale.intent.action.EDIT_SETTING
sleep 3
adb exec-out screencap -p > device-out/plugin.png

echo "=== Links"
top() { adb shell dumpsys activity activities | grep -E 'mResumedActivity|ResumedActivity:' | head -2; }
for link in 'sofbus24://stop/0012' 'sofbus24://stop/0012?line=6' 'sofbus24://stop/100007'; do
  stop_app
  adb shell "am start -W -a android.intent.action.VIEW -d '$link'"
  sleep 7
  check "$link" 'VirtualBoardsTime' "$(top)"
  adb exec-out screencap -p > "device-out/link-$(tr -c 'a-z0-9\n' '-' <<<"$link").png"
done
for link in 'sofbus24://stop/9999' 'sofbus24://stop/abc' 'sofbus24://stop' 'sofbus24://stop/1/2' 'sofbus24://stop/0012?line=%25%27'; do
  stop_app
  adb shell "am start -W -a android.intent.action.VIEW -d '$link'" > /dev/null
  sleep 2
  # The home screen is shown again
  TOP=$(top)
  if [ -z "$TOP" ] || grep -q $PKG <<<"$TOP"; then fail "bad link $link" "$TOP"; else pass "bad link $link"; fi
done
adb shell "am start -W -n $PKG/bg.znestorov.sofbus24.automation.StopLinkActivity" > /dev/null
adb shell "am start -W -n $PKG/bg.znestorov.sofbus24.automation.StopLinkActivity -d mailto:x" > /dev/null
sleep 2

echo "=== Widget"
screen() { # the texts and the ids on the screen
  adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1; adb shell cat /data/local/tmp/ui.xml; }
# tap REGEX - tap the first view that matches
tap() {
  local xy
  for i in 1 2 3 4 5; do
    xy=$(screen | grep -oE '<node [^>]*>' | grep -E -- "$1" | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
    [ -n "$xy" ] && break; sleep 2
  done
  [ -n "$xy" ] || { echo "not found: $1"; return 1; }
  set -- $xy
  adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 2
}
shot() { adb exec-out screencap -p > "device-out/$1.png"; }
# configure - choose the stop in the settings of the widget
configure() {
  tap automation_plugin_choose_stop && tap 'text="[^"]*\(1287\)"' && shot widget-settings && tap automation_plugin_save; }
ROW='text="[^"]+" resource-id="[^"]*arrivals_widget_direction"'
MINUTES_VIEW='text="[0-9]+ (min|мин)" resource-id="[^"]*arrivals_widget_minutes"'
# resize - tap on the background of the test launcher
resize() { adb shell input tap 160 580; sleep 3; }
# type_stop NUMBER - type the stop in the settings of the widget
type_stop() {
  for i in 1 2 3; do
    tap 'automation_plugin_stop"'; adb shell input text "$1"; sleep 1
    grep -q "text=\"$1\"" <<<"$(screen)" && break
  done
  grep -q 'mInputShown=true' <<<"$(adb shell dumpsys input_method)" && { adb shell input keyevent KEYCODE_BACK; sleep 1; }
  tap automation_plugin_save; }
widget_settings() { adb shell "run-as $PKG cat shared_prefs/arrivals_widget.xml" 2>&1; }
preferences true en
adb shell appwidget grantbind --package probe.app --user 0
adb shell am start -W -n probe.app/.WidgetHost > /dev/null; sleep 3
check "widget settings are opened" 'ArrivalsWidgetActivity' "$(top)"
tap automation_plugin_save
check "widget needs a stop" 'ArrivalsWidgetActivity' "$(top)"
configure; sleep 9
shot widget
check "widget is configured" 'configured=-1' "$(adb logcat -d -s WidgetHost)"
check "widget settings are saved" 'stop_[0-9]+">1287<' "$(widget_settings)"
UI=$(screen)
check "widget shows the stop" 'text="PL. ORLOV MOST \(1287\)"' "$UI"
if [ $NETWORK = 1 ]; then
  check "widget shows the arrivals" "$ROW" "$UI"
  check "widget shows the minutes" "$MINUTES_VIEW" "$UI"
  resize; shot widget-tiles; UI=$(screen)
  check "low widget has tiles" "$MINUTES_VIEW" "$UI"
  echo "$UI" | grep -oE '<node [^>]*>' | grep -E 'id/background|arrivals_widget_(refresh|line|minutes|time)"' | grep -oE '(resource-id|bounds)="[^"]*"' | paste - - | head -5
  if grep -qE "$ROW" <<<"$UI"; then fail "low widget has no rows" "$UI"; else pass "low widget has no rows"; fi
  resize; shot widget-tiles-large
  check "medium widget has tiles" "$MINUTES_VIEW" "$(screen)"
  resize
  check "high widget has rows again" "$ROW" "$(screen)"
  # Wait for the cache to expire
  sleep 32
  adb shell svc wifi disable; adb shell svc data disable; sleep 8
  tap arrivals_widget_refresh; sleep 9
  shot widget-no-network
  UI=$(screen)
  check "widget shows the error" 'arrivals_widget_text' "$UI"
  if grep -qE "$ROW" <<<"$UI"; then fail "widget replaces the old arrivals" "$UI"; else pass "widget replaces the old arrivals"; fi
  adb shell svc wifi enable; adb shell svc data enable
  for i in $(seq 1 15); do grep -q network_error <<<"$(status '/v1/arrivals?stop=0012')" || break; sleep 3; done
  tap arrivals_widget_refresh; sleep 9
  check "widget is refreshed" "$ROW" "$(screen)"
fi
tap arrivals_widget_stop; sleep 6
check "widget opens the arrivals" 'VirtualBoardsTime' "$(top)"
shot widget-tapped
if [ $NETWORK = 1 ]; then
  preferences true bg
  adb shell cmd uimode night yes > /dev/null 2>&1
  adb shell am start -W -f 0x10008000 -n probe.app/.WidgetHost > /dev/null; sleep 3
  type_stop 100007; sleep 9
  shot widget-metro-dark
  check "typed metro stop in Bulgarian" 'text="[0-9]+ мин"' "$(screen)"
  resize; shot widget-metro-dark-tiles
  resize; shot widget-metro-dark-tiles-large
fi
# Without the flags only the existing task is shown
adb shell am start -W -f 0x10008000 -n probe.app/.WidgetHost --ez delete true > /dev/null; sleep 5
if grep -q 'stop_' <<<"$(widget_settings)"; then fail "settings of a deleted widget" "$(widget_settings)"; else pass "settings of a deleted widget"; fi
# After the deletion, because a stopped application isn't notified about it
adb shell cmd uimode night no > /dev/null 2>&1
preferences true en

if [ "$SDK" -ge 36 ]; then
  # The launchers are different, so this is only for the screenshots
  echo "--- Widget in the real launcher"
  adb shell input keyevent KEYCODE_HOME; sleep 3
  read -r W H <<<"$(adb shell wm size | tail -1 | grep -oE '[0-9]+' | tr '\n' ' ')"
  adb shell input swipe $((W / 2)) $((H * 45 / 100)) $((W / 2)) $((H * 45 / 100)) 1500; sleep 2
  shot launcher-1-menu
  tap 'text="Widgets"'; sleep 3
  shot launcher-2-widgets
  tap 'text="Browse"'
  for i in $(seq 1 12); do
    grep -q 'Софбус 24' <<<"$(screen)" && break
    adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 45 / 100)) 400; sleep 1
  done
  # It may be under the tabs at the bottom
  adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 45 / 100)) 400; sleep 2
  tap 'Софбус 24'
  adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 55 / 100)) 400; sleep 2
  shot launcher-3-application
  screen > device-out/launcher-3.xml
  tap 'widget_preview|WidgetImageView|Sofbus 24: Arrivals|Софбус 24: Пристигания'
  shot launcher-4-widget
  screen > device-out/launcher-4.xml
  tap 'text="Add"'; sleep 2
  configure; sleep 9
  # Hide the frame for resizing
  adb shell input keyevent KEYCODE_HOME; sleep 2
  shot home-screen
  if grep -q arrivals_widget_stop <<<"$(screen)"; then pass "widget on the home screen"
    # Drag the bottom handle of the frame for resizing, which is shown after a long press
    read -r X1 Y1 X2 Y2 <<<"$(screen | grep -oE '<node [^>]*>' | grep 'resource-id="android:id/background"' | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')"
    X=$(((X1 + X2) / 2)); Y=$(((Y1 + Y2) / 2))
    adb shell input swipe $X $Y $X $Y 1200; sleep 2
    shot home-screen-frame
    adb shell input swipe $X $Y2 $X $((Y1 + 60)) 1500; sleep 3
    adb shell input keyevent KEYCODE_HOME; sleep 2
    shot home-screen-low
    UI=$(screen)
    if grep -qE "$MINUTES_VIEW" <<<"$UI" && ! grep -qE "$ROW" <<<"$UI"; then pass "low widget on the home screen"
    else echo "SKIP: the widget isn't resized on the home screen"; fi
  else echo "SKIP: the widget can't be added to this launcher automatically"; screen > device-out/launcher-5.xml; fi
fi
preferences false en

echo "=== The UI and the API at the same time"
stop_app
# The start screen is already chosen, so the UI replaces the database immediately
echo "<map><int name=\"user_choice\" value=\"0\" /></map>" > home.xml
write_file "shared_prefs/home_screen.xml" home.xml
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION
adb shell pm grant $PKG android.permission.ACCESS_COARSE_LOCATION
BEFORE=$(adb shell run-as $PKG stat -c %Y databases/sofbus24.db)
adb shell am start -W -n $PKG/.HomeScreenSelect > /dev/null &
# The loop is on the device, because adb is too slow for this
LOOP=$(adb shell "for i in \$(seq 1 15); do content call --uri $API --method status --arg '/v1/stops?query=1287'; done" 2>&1)
wait
check "15 queries during the start" '^15$' "$(grep -c 'count=1' <<<"$LOOP")"
sleep 8
AFTER=$(adb shell run-as $PKG stat -c %Y databases/sofbus24.db)
[ "$BEFORE" != "$AFTER" ] && pass "the UI replaced the database meanwhile" || fail "the UI replaced the database meanwhile" "$BEFORE"
adb exec-out screencap -p > device-out/launch.png
check "query after the start" 'count=1' "$(status '/v1/stops?query=1287')"
check "favourites are kept" '6824' "$(adb exec-out run-as $PKG cat databases/favourites.db > kept.db; python3 -c "import sqlite3; print(sqlite3.connect('kept.db').execute('select id from favourites').fetchall())")"

if [ "$SDK" -ge 36 ]; then
  echo "=== AppFunctions $(adb shell getprop ro.build.version.sdk_full)"
  # The functions are indexed in the background after the installation
  for i in $(seq 1 20); do
    RESULT=$(probe function function=findStops query=orlov limit=2)
    grep -q 1287 <<<"$RESULT" && break
    sleep 3
  done
  echo "$RESULT" | cut -c1-1200
  check "assistant: findStops" '1287' "$RESULT"
  check "assistant: getSavedStops respects the switch" 'access_disabled' "$(probe function function=getSavedStops)"
  check "assistant: getArrivals respects the switch" 'access_disabled' "$(probe function function=getArrivals line=76)"
  check "assistant: empty stop is the same as no stop" 'access_disabled' "$(probe function function=getArrivals stop= line=76)"
  [ $NETWORK = 1 ] && check "assistant: getArrivals" '"minutes"' "$(probe function function=getArrivals stop=1287)"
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
    [ $NETWORK = 1 ] && check "getArrivals" 'minutes' "$(run getArrivals '{"stop":"1287"}')"
    preferences true en
    check "getSavedStops" '1287' "$(run getSavedStops '{}')"
  fi
fi

echo "=== The switch in the settings"
preferences false en
adb root > /dev/null; sleep 4; "$ADB" wait-for-device
adb shell am start -W -n $PKG/.Preferences > /dev/null
sleep 3
XY=
for i in $(seq 1 8); do
  adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1
  XY=$(adb shell cat /data/local/tmp/ui.xml | grep -oE 'text="Share favorite stops"[^>]*bounds="[^"]*"' | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')
  [ -n "$XY" ] && break
  adb shell input swipe 160 450 160 250 300; sleep 2
done
adb exec-out screencap -p > device-out/settings-off.png
read -r X1 Y1 X2 Y2 <<<"$XY"
if [ -n "$XY" ]; then
  adb shell input tap $(((X1 + X2) / 2)) $(((Y1 + Y2) / 2)); sleep 2
  adb exec-out screencap -p > device-out/settings-on.png
  check "turned on from the settings" 'status=ok' "$(status /v1/saved)"
  adb shell input tap $(((X1 + X2) / 2)) $(((Y1 + Y2) / 2)); sleep 2
  check "turned off from the settings" 'status=access_disabled' "$(status /v1/saved)"
else
  fail "the switch is in the settings" "$(adb shell cat /data/local/tmp/ui.xml)"
fi

echo "=== Tasker plugin with the screen off"
# It is the last one, because the emulator with API 24 hangs after turning on the screen
preferences true en
adb shell input keyevent KEYCODE_SLEEP; sleep 2
stop_app
adb shell dumpsys power | grep -E 'mWakefulness='
FIRED=$(probe fire stop=1287)
echo "$FIRED" | cut -c1-60
[ $NETWORK = 1 ] && check "plugin, screen off, not running" 'code=-1 .*%status=ok' "$FIRED"

echo "=== Crashes"
if adb logcat -d | grep -A15 'FATAL EXCEPTION'; then fail "no crashes" "see above"; else pass "no crashes"; fi
echo "Failed checks: $FAILED"
[ $FAILED = 0 ]
