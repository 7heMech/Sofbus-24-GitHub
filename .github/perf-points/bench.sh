#!/usr/bin/env bash
# Controlled alternating before/after benchmarks on the same Android emulator (>=20 measured runs per variant).
set -uo pipefail
mkdir -p device-out
export PATH="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}/platform-tools:$PATH"
ADB=$(command -v adb)
adb() { timeout 60 "$ADB" "$@"; }

PKG=bg.znestorov.sofbus24.main
DATA=/data/data/$PKG
SHARD=${SHARD:?SHARD required}
VARIANTS=${VARIANTS:?VARIANTS required}
ROUNDS=${ROUNDS:-6}  # Round 1 = warm-up, rounds 2..6 = measured
ITERS=${ITERS:-5}
FAILED=0
MOCK_PID=""
RES_LOG=device-out/bench-${SHARD}.log
: > "$RES_LOG"

cleanup() {
  [ -n "$MOCK_PID" ] && kill "$MOCK_PID" 2>/dev/null || true
  adb logcat -d > "device-out/logcat-${SHARD}.txt" || true
}
trap cleanup EXIT

fail() { echo "FAIL: $1"; FAILED=$((FAILED + 1)); }
shot() { adb exec-out screencap -p > "device-out/$1.png"; }
screen() { adb shell 'uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 && cat /data/local/tmp/ui.xml' 2>/dev/null; }
top_act() { adb shell dumpsys activity activities | grep -E 'mResumedActivity|ResumedActivity:' | head -2; }

wait_top() {
  local pat="$1" deadline=$((SECONDS + ${2:-15}))
  while :; do
    TOP=$(top_act)
    grep -qE -- "$pat" <<<"$TOP" && return 0
    [ "$SECONDS" -ge "$deadline" ] && return 1
    sleep 0.25
  done
}

wait_screen() {
  local pat="$1" deadline=$((SECONDS + ${2:-15}))
  while :; do
    UI=$(screen)
    grep -qE -- "$pat" <<<"$UI" && return 0
    [ "$SECONDS" -ge "$deadline" ] && return 1
    sleep 0.4
  done
}

tap() {
  local pat="$1" tries="${2:-6}" post="${3:-0.4}" xy="" i ui
  for i in $(seq 1 "$tries"); do
    ui=$(screen)
    xy=$(grep -oE '<node [^>]*>' <<<"$ui" | grep -E -- "$pat" | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
    [ -n "$xy" ] && break
    [ "$i" -lt "$tries" ] && sleep 0.6
  done
  [ -n "$xy" ] || { fail "tap not found: $pat"; return 1; }
  set -- $xy
  adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
  [ "$post" != "0" ] && sleep "$post"
  return 0
}

tap_home_tab() {
  local idx="$1" ui xy x1 y1 x2 y2 cx cy
  ui=$(screen)
  xy=$(grep -oE '<node [^>]*>' <<<"$ui" | grep 'sofbus24_tabs' | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
  [ -n "$xy" ] || { fail "sofbus24_tabs not found"; return 1; }
  set -- $xy
  x1=$1; y1=$2; x2=$3; y2=$4
  cx=$(( x1 + (x2 - x1) * (2 * idx + 1) / 6 ))
  cy=$(( (y1 + y2) / 2 ))
  adb shell input tap "$cx" "$cy"
  sleep 0.6
}

open_drawer() {
  # Tap ActionBar home/hamburger button (immune to Android 16 edge-back gesture)
  local attempt ui xy
  for attempt in 1 2 3; do
    ui=$(screen)
    if grep -qE 'Най-близки спирки|Closest stations' <<<"$ui"; then
      return 0
    fi
    xy=$(grep -oE '<node [^>]*>' <<<"$ui" | grep -E 'resource-id="android:id/home"|resource-id="android:id/up"' | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
    if [ -n "$xy" ]; then
      set -- $xy
      adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
    else
      xy=$(grep -oE '<node [^>]*>' <<<"$ui" | grep -E 'text="Софбус 24"|text="Sofbus 24"' | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
      if [ -n "$xy" ]; then
        set -- $xy
        adb shell input tap $(( $1 > 40 ? $1 - 45 : 40 )) $(( ($2 + $4) / 2 ))
      fi
    fi
    sleep 0.6
    wait_screen 'Най-близки спирки|Closest stations' 4 && return 0
  done
  return 1
}

# Sign all APKs with a single key and verify md5sum after EVERY install
TOOLS=$(ls -d "${ANDROID_HOME:-$ANDROID_SDK_ROOT}"/build-tools/* | sort -V | tail -1)
keytool -genkeypair -keystore key -storepass android -alias a -keyalg RSA -dname CN=test 2>/dev/null
for v in $VARIANTS; do
  "$TOOLS/apksigner" sign --ks key --ks-pass pass:android "apk/$v.apk" || exit 1
done

install_apk() {
  local v="$1" f="apk/$1.apk"
  adb install -r "$f" > /dev/null || { sleep 2; adb install -r "$f"; } || exit 1
  local installed=$(adb shell "md5sum \$(pm path $PKG | cut -d: -f2)" | cut -d' ' -f1)
  local expected=$(md5sum < "$f" | cut -d' ' -f1)
  [ "$installed" = "$expected" ] || { echo "ERROR: $v md5 mismatch ($installed != $expected)"; exit 1; }
}

setup_app_data() {
  local auto_upd="${1:-false}"
  adb shell am force-stop $PKG
  rm -f favourites.db
  python3 - "$auto_upd" <<'PY'
import sqlite3, sys
auto_upd = sys.argv[1]
db = sqlite3.connect('favourites.db')
db.execute('CREATE TABLE favourites (id INTEGER PRIMARY KEY, name TEXT NOT NULL, latitude TEXT NOT NULL, longitude TEXT NOT NULL, codeo TEXT NOT NULL, date_added TEXT NOT NULL, date_last_access TEXT NOT NULL, usage_count INTEGER NOT NULL, position INTEGER NOT NULL)')
stops = [
    (2327, 'ХОТЕЛ ПЛИСКА', '42.6755579727', '23.3588933149'),
    (1287, 'ПЛ. ОРЛОВ МОСТ', '42.689337378', '23.3389001392'),
    (1288, 'ПЛ. ОРЛОВ МОСТ', '42.689723894', '23.3388643221'),
    (1311, 'ПЛ. СТОЧНА ГАРА', '42.7050587196', '23.3309237046'),
    (1275, 'ПЛ. ЛЪВОВ МОСТ', '42.7050852558', '23.3254221059'),
    (1194, 'УМБАЛ СВ. АННА', '42.6626478134', '23.376438429'),
    (2593, 'ХЕРМЕС ПАРК', '42.6600138958', '23.380843481'),
    (1903, 'УЛ. ГЕН. ГУРКО', '42.6905962556', '23.3320875471'),
    (764,  'НСБАЛ ПО ОНКОЛОГИЯ', '42.6627264817', '23.3580378586'),
    (12,   '140-ТО СОУ', '42.7459592407', '23.2748443371'),
    (6824, 'МЕТРОСТАНЦИЯ К. ВЕЛИЧКОВ', '42.7020186449', '23.297053699'),
    (2326, 'ХОТЕЛ ПЛИСКА', '42.6752', '23.3584'),
    (400,  'ХОТЕЛ ХИЛТЪН', '42.6823817681', '23.3208928878'),
    (1000, 'УЛ. ЛОКОМОТИВ', '42.72898704', '23.3192319728'),
    (1700, 'СУ СВ.КЛИМЕНТ ОХРИДСКИ', '42.6922010351', '23.3352866316'),
]
for i, (num, name, lat, lon) in enumerate(stops):
    db.execute('INSERT INTO favourites VALUES (?,?,?,?,?,?,?,?,?)', (num, name, lat, lon, '', '01.12.2026, 10:00', '01.12.2026, 10:00', 1, i + 1))
db.execute('PRAGMA user_version = 3')
db.commit()
open('home_screen.xml', 'w').write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <int name=\"user_choice\" value=\"0\" />\n</map>\n")
open('prefs.xml', 'w').write(f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="appLanguage">bg</string>
    <boolean name="vehicleExtras" value="true" />
    <boolean name="automaticUpdate" value="{auto_upd}" />
</map>
""")
PY
  adb push favourites.db home_screen.xml prefs.xml /data/local/tmp/ > /dev/null
  adb shell "mkdir -p $DATA/shared_prefs $DATA/databases
    cp /data/local/tmp/home_screen.xml $DATA/shared_prefs/
    cp /data/local/tmp/prefs.xml $DATA/shared_prefs/${PKG}_preferences.xml
    cp /data/local/tmp/favourites.db $DATA/databases/
    rm -f $DATA/databases/favourites.db-journal $DATA/databases/favourites.db-wal $DATA/databases/favourites.db-shm
    rm -f $DATA/databases/sofbus24.db $DATA/databases/sofbus24.db-journal
    rm -f $DATA/databases/schedule.db $DATA/databases/schedule.db-journal
    rm -f $DATA/shared_prefs/application_update.xml
    U=\$(stat -c %u $DATA); chown -R \$U:\$U $DATA/shared_prefs $DATA/databases; restorecon -R $DATA"
}

launch_home() {
  adb shell am force-stop $PKG; sleep 0.4
  adb shell am start -n $PKG/.HomeScreenSelect > /dev/null
  wait_top '\.Sofbus24' 25 || { fail "Sofbus24 did not open"; return 1; }
  wait_screen 'favourites_search' 15 || { fail "Favourites tab not visible"; return 1; }
  return 0
}

# Start mock server + root + permissions
FIRST_VAR=$(awk '{print $1}' <<<"$VARIANTS")
install_apk "$FIRST_VAR"
adb root > /dev/null; sleep 2; "$ADB" wait-for-device; sleep 1
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do adb shell pm grant $PKG android.permission.$p; done
adb logcat -G 16M

python3 .github/perf-points/mock_server.py --port 18080 --log "device-out/mock-${SHARD}.log" &
MOCK_PID=$!
sleep 1
adb reverse tcp:18080 tcp:18080
adb emu geo fix 23.3389 42.6893 || true

# ==============================================================================
# SHARD: stop-control or stop-opt (25 measured stop opens + refreshes + returns)
# ==============================================================================
if [ "$SHARD" = "stop-control" ] || [ "$SHARD" = "stop-opt" ]; then
  for round in $(seq 1 "$ROUNDS"); do
    for v in $VARIANTS; do
      echo "=== round=$round variant=$v ==="
      install_apk "$v"
      setup_app_data false
      launch_home || exit 1
      # Warm 1st open so DB is copied & indexed before measuring steady state (also logs cold!)
      [ "$round" -gt 1 ] && echo "### $v round=$round" >> "$RES_LOG"
      adb logcat -c
      for iter in $(seq 1 "$ITERS"); do
        tap 'text="ХОТЕЛ ПЛИСКА"' 6 0.1 || exit 1
        wait_top 'VirtualBoardsTime' 15 || { fail "$v r$round i$iter open failed"; exit 1; }
        wait_screen 'vb_time_item_vehicle_caption' 10 || { fail "$v r$round i$iter rows missing"; exit 1; }
        [ "$round" = 2 ] && [ "$iter" = 1 ] && shot "stop-${v}-open"
        # Refresh once
        tap 'action_vb_time_refresh' 5 1.0 || exit 1
        [ "$round" = 2 ] && [ "$iter" = 1 ] && shot "stop-${v}-refresh"
        # Return to Favourites
        adb shell input keyevent KEYCODE_BACK
        wait_top '\.Sofbus24' 10 || { fail "$v r$round i$iter back failed"; exit 1; }
        sleep 0.5
      done
      [ "$round" -gt 1 ] && adb logcat -d -s PERF:I >> "$RES_LOG"
    done
  done

  # Extra verification on stop-opt: keep-alive connections, offline retry, remove-fav DB leak, SERIAL_EXECUTOR check
  if [ "$SHARD" = "stop-opt" ]; then
    for v in $VARIANTS; do
      echo "=== extra checks for $v ==="
      install_apk "$v"
      setup_app_data false
      launch_home || exit 1
      # Fresh mock log per variant to count exact TCP connections for cookies + POST
      kill "$MOCK_PID" 2>/dev/null || true
      python3 .github/perf-points/mock_server.py --port 18080 --log "device-out/keepalive-${v}.log" &
      MOCK_PID=$!; sleep 1
      adb logcat -c
      tap 'text="ХОТЕЛ ПЛИСКА"' 6 0.1
      wait_top 'VirtualBoardsTime' 15 || fail "extra open $v"
      wait_screen 'vb_time_item_vehicle_caption' 10 || true
      adb shell input keyevent KEYCODE_BACK; wait_top '\.Sofbus24' 10 || true
      # Remove 1 favourite and check dbCounter + meminfo DATABASES
      adb logcat -c
      tap 'favourites_item_settings' 5 0.5
      tap 'text="Премахни"|text="Remove"' 5 0.5
      tap 'text="Да"|text="Yes"|resource-id="android:id/button1"' 5 1.0
      adb logcat -d -s PERF:I > "device-out/remove-fav-${v}.log"
      adb shell dumpsys meminfo $PKG > "device-out/meminfo-remove-${v}.txt"
      # Offline check
      adb shell 'svc wifi disable; svc data disable'; sleep 2
      adb logcat -c
      tap 'text="ПЛ. ОРЛОВ МОСТ"' 6 2.5
      adb logcat -d -s PERF:I > "device-out/offline-${v}.log"
      adb shell 'svc wifi enable; svc data enable'; sleep 6
    done
    # Wait until network is truly back before SERIAL_EXECUTOR test
    for _ in $(seq 1 15); do
      adb shell dumpsys connectivity | grep -q 'CONNECTED/CONNECTED' && break
      sleep 1
    done
    # Cache tap coordinates of 'ХОТЕЛ ПЛИСКА' so we can tap immediately right after Sofbus24 opens
    setup_app_data false
    launch_home || true
    PLISKA_XY=$(screen | grep -oE '<node [^>]*>' | grep 'text="ХОТЕЛ ПЛИСКА"' | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
    set -- $PLISKA_XY
    PLISKA_CX=$((($1 + $3) / 2))
    PLISKA_CY=$((($2 + $4) / 2))
    # CheckForUpdatesAsync SERIAL_EXECUTOR blocking test (restart mock with 2.5s config delay -> 5.0s for APP+DB)
    kill "$MOCK_PID" 2>/dev/null || true
    python3 .github/perf-points/mock_server.py --port 18080 --config-delay 2.5 --log "device-out/serial-mock.log" &
    MOCK_PID=$!; sleep 1
    for v in $VARIANTS; do
      install_apk "$v"
      setup_app_data true
      adb logcat -c
      adb shell am force-stop $PKG; sleep 0.4
      adb shell am start -n $PKG/.HomeScreenSelect > /dev/null
      wait_top '\.Sofbus24' 25 || true
      # Wait just until Favourites list finishes rendering, then tap IMMEDIATELY while CheckForUpdatesAsync is in flight
      for _ in $(seq 1 20); do
        adb logcat -d -s PERF:I | grep -q 'fav_load_list' && break
        sleep 0.1
      done
      sleep 0.2
      adb shell input tap "$PLISKA_CX" "$PLISKA_CY"
      wait_top 'VirtualBoardsTime' 20 || true
      sleep 1
      adb logcat -d -s PERF:I > "device-out/serial-${v}.log"
    done
  fi

# ==============================================================================
# SHARD: lists-sched (20 measured Schedule taps + Search + Scrolling gfxinfo)
# ==============================================================================
elif [ "$SHARD" = "lists-sched" ]; then
  ITERS=4
  for round in $(seq 1 "$ROUNDS"); do
    for v in $VARIANTS; do
      echo "=== lists-sched round=$round variant=$v ==="
      install_apk "$v"
      setup_app_data false
      launch_home || exit 1
      [ "$round" -gt 1 ] && echo "### $v round=$round" >> "$RES_LOG"

      # A) Schedule tab: 4 line taps per round (20 measured total)
      tap_home_tab 2
      wait_screen 'schedule_vehicle_search' 10 || exit 1
      adb logcat -c
      for iter in $(seq 1 "$ITERS"); do
        tap 'schedule_item_vehicle_caption' 5 0.3 || exit 1
        wait_screen 'resource-id="android:id/text1"' 10 || { fail "ChooseDir $v r$round i$iter"; exit 1; }
        if [ "$iter" -lt "$ITERS" ]; then
          adb shell input keyevent KEYCODE_BACK; sleep 0.4
        fi
      done
      # Open PublicTransport on last tap and fling 4x with gfxinfo
      tap 'resource-id="android:id/text1"' 5 0.3 || exit 1
      wait_top 'PublicTransport' 10 || exit 1
      wait_screen 'pt_item_station_name' 10 || exit 1
      [ "$round" = 2 ] && shot "pt-${v}"
      adb shell dumpsys gfxinfo $PKG reset > /dev/null
      for _ in 1 2 3 4; do adb shell input swipe 540 1900 540 500 200; sleep 0.3; done
      [ "$round" -gt 1 ] && {
        echo "### GFX_PT $v round=$round" >> "device-out/gfx-${SHARD}.log"
        adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames|Janky frames|percentile|Number Slow UI' >> "device-out/gfx-${SHARD}.log"
      }
      adb shell input keyevent KEYCODE_BACK
      wait_top '\.Sofbus24' 10 || exit 1

      # B) Search tab: search 'ul.' (300 rows) & fling 4x
      tap_home_tab 1
      wait_screen 'vb_search' 10 || exit 1
      tap 'vb_search' 5 0.2
      adb shell input text "ul."
      adb shell input keyevent KEYCODE_ENTER
      wait_screen 'vb_item_station_name' 10 || exit 1
      [ "$round" = 2 ] && shot "search-${v}"
      adb shell dumpsys gfxinfo $PKG reset > /dev/null
      for _ in 1 2 3 4; do adb shell input swipe 540 1900 540 500 200; sleep 0.3; done
      [ "$round" -gt 1 ] && {
        echo "### GFX_SEARCH $v round=$round" >> "device-out/gfx-${SHARD}.log"
        adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames|Janky frames|percentile|Number Slow UI' >> "device-out/gfx-${SHARD}.log"
      }
      [ "$round" -gt 1 ] && adb logcat -d -s PERF:I >> "$RES_LOG"

      # C) On round 2, also check ClosestStationsList pagination bug ('orl') & scroll 5 pages
      if [ "$round" = 2 ]; then
        adb logcat -c
        adb shell input swipe 10 1000 700 1000 250; sleep 0.6
        tap 'text="Най-близки спирки"|text="Closest stations"' 5 0.3
        wait_top 'ClosestStationsList' 14 || fail "cslist $v"
        wait_screen 'cs_list_search' 10 || true
        # Scroll 5 pages first
        adb shell dumpsys gfxinfo $PKG reset > /dev/null
        for _ in 1 2 3 4 5 6; do adb shell input swipe 540 1900 540 500 200; sleep 0.35; done
        echo "### GFX_CS_SCROLL $v" >> "device-out/gfx-${SHARD}.log"
        adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames|Janky frames|percentile|Number Slow UI' >> "device-out/gfx-${SHARD}.log"
        # Now type 'orl' to verify partial-page bug (4x duplicate page=2 vs 1x clean)
        tap 'cs_list_search' 5 0.3
        adb shell input text "orl"
        sleep 1.5
        shot "cslist-orl-${v}"
        adb logcat -d -s PERF:I > "device-out/cslist-orl-${v}.log"
        adb shell input keyevent KEYCODE_BACK; sleep 0.3
        adb shell input keyevent KEYCODE_BACK
      fi
    done
  done

# ==============================================================================
# SHARD: loc-map (20 measured opens of ClosestStationsMap, ClosestStationsList, DroidTrans)
# ==============================================================================
elif [ "$SHARD" = "loc-map" ]; then
  ITERS=4
  # Seed a fresh GPS fix once on the emulator before rounds
  adb emu geo fix 23.3389 42.6893 || true
  for round in $(seq 1 "$ROUNDS"); do
    for v in $VARIANTS; do
      echo "=== loc-map round=$round variant=$v ==="
      install_apk "$v"
      setup_app_data false
      launch_home || exit 1
      # Feed GPS fix so lastKnownLocation is populated (realistic phone state)
      adb emu geo fix 23.3389 42.6893 || true
      [ "$round" -gt 1 ] && echo "### $v round=$round" >> "$RES_LOG"
      adb logcat -c
      for iter in $(seq 1 "$ITERS"); do
        # 1. ClosestStationsMap from toolbar
        _prev_m=$(adb logcat -d -s PERF:I | grep -c 'map_tap_to_markers' || true)
        tap 'action_closest_stations_map' 5 0.1 || exit 1
        wait_top 'ClosestStationsMap' 14 || { fail "Map $v r$round i$iter"; exit 1; }
        for _ in $(seq 1 24); do
          [ "$(adb logcat -d -s PERF:I | grep -c 'map_tap_to_markers' || true)" -gt "$_prev_m" ] && break
          sleep 0.25
        done
        sleep 0.3
        [ "$round" = 2 ] && [ "$iter" = 1 ] && shot "map-${v}"
        adb shell input keyevent KEYCODE_BACK
        wait_top '\.Sofbus24' 10 || exit 1

        # 2. DroidTrans from toolbar
        tap 'action_droidtrans' 5 0.1 || exit 1
        wait_top 'DroidTrans' 14 || { fail "DroidTrans $v r$round i$iter"; exit 1; }
        sleep 0.5
        [ "$round" = 2 ] && [ "$iter" = 1 ] && shot "droidtrans-${v}"
        adb shell input keyevent KEYCODE_BACK
        wait_top '\.Sofbus24' 10 || exit 1

        # 3. ClosestStationsList from nav drawer
        open_drawer || { fail "drawer $v r$round i$iter"; exit 1; }
        tap 'text="Най-близки спирки"|text="Closest stations"' 5 0.1 || exit 1
        wait_top 'ClosestStationsList' 14 || { fail "CSList $v r$round i$iter"; exit 1; }
        sleep 0.4
        [ "$round" = 2 ] && [ "$iter" = 1 ] && shot "cslist-${v}"
        adb shell input keyevent KEYCODE_BACK
        wait_top '\.Sofbus24' 10 || exit 1
      done
      [ "$round" -gt 1 ] && adb logcat -d -s PERF:I >> "$RES_LOG"
    done
  done

# ==============================================================================
# SHARD: serial-test (5x CheckForUpdatesAsync blocking arrivals on SERIAL_EXECUTOR)
# ==============================================================================
elif [ "$SHARD" = "serial-test" ]; then
  kill "$MOCK_PID" 2>/dev/null || true
  python3 .github/perf-points/mock_server.py --port 18080 --config-delay 2.5 --log "device-out/serial-mock.log" &
  MOCK_PID=$!; sleep 1
  setup_app_data false
  launch_home || exit 1
  PLISKA_XY=$(screen | grep -oE '<node [^>]*>' | grep 'text="ХОТЕЛ ПЛИСКА"' | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
  set -- $PLISKA_XY
  PLISKA_CX=$((($1 + $3) / 2))
  PLISKA_CY=$((($2 + $4) / 2))
  echo "Cached PLISKA tap at ($PLISKA_CX, $PLISKA_CY)"
  for round in 1 2 3 4 5; do
    for v in $VARIANTS; do
      echo "=== serial-test round=$round variant=$v ==="
      install_apk "$v"
      setup_app_data true
      echo "### $v round=$round" >> "$RES_LOG"
      adb logcat -c
      adb shell am force-stop $PKG; sleep 0.4
      adb shell am start -n $PKG/.HomeScreenSelect > /dev/null
      wait_top '\.Sofbus24' 25 || { fail "serial $v r$round no Sofbus24"; continue; }
      for _ in $(seq 1 30); do
        adb logcat -d -s PERF:I | grep -q 'fav_load_list' && break
        sleep 0.1
      done
      sleep 0.8
      adb shell input tap "$PLISKA_CX" "$PLISKA_CY"
      sleep 0.3
      if ! adb logcat -d -s PERF:I | grep -q 'fav_bar_to_choose'; then
        tap 'text="ХОТЕЛ ПЛИСКА"' 3 0.1 || true
      fi
      wait_top 'VirtualBoardsTime' 20 || { fail "serial $v r$round no VirtualBoardsTime"; }
      sleep 0.5
      adb logcat -d -s PERF:I >> "$RES_LOG"
    done
  done

# ==============================================================================
# SHARD: cslist-check (verify partial-page 'orl' fix + 5x ClosestStationsList scroll)
# ==============================================================================
elif [ "$SHARD" = "cslist-check" ]; then
  adb emu geo fix 23.3389 42.6893 || true
  for round in 1 2 3 4 5; do
    for v in $VARIANTS; do
      echo "=== cslist-check round=$round variant=$v ==="
      install_apk "$v"
      setup_app_data false
      launch_home || exit 1
      adb emu geo fix 23.3389 42.6893 || true
      # Open nav drawer via ActionBar home button (immune to Android 16 back gesture)
      open_drawer || { fail "drawer $v r$round"; exit 1; }
      tap 'text="Най-близки спирки"|text="Closest stations"' 5 0.2 || exit 1
      wait_top 'ClosestStationsList' 14 || { fail "cslist $v r$round"; exit 1; }
      wait_screen 'cs_list_search' 10 || exit 1
      echo "### $v round=$round" >> "$RES_LOG"
      adb logcat -c
      adb shell dumpsys gfxinfo $PKG reset > /dev/null
      for _ in 1 2 3 4 5; do adb shell input swipe 540 1900 540 500 200; sleep 0.35; done
      echo "### GFX_CS_SCROLL $v round=$round" >> "device-out/gfx-${SHARD}.log"
      adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames|Janky frames|percentile|Number Slow UI' >> "device-out/gfx-${SHARD}.log"
      adb logcat -d -s PERF:I >> "$RES_LOG"
      if [ "$round" = 1 ]; then
        adb logcat -c
        tap 'cs_list_search' 5 0.3
        adb shell input text "orl"
        sleep 1.8
        adb shell input keyevent KEYCODE_BACK; sleep 0.3
        adb shell input swipe 540 1900 540 400 250; sleep 0.5
        shot "cslist-orl-bottom-${v}"
        adb logcat -d -s PERF:I > "device-out/cslist-orl-${v}.log"
      fi
    done
  done
fi

# Summarize controlled results cleanly
python3 - "$RES_LOG" <<'PY'
import collections, re, statistics as st, sys
data = collections.defaultdict(lambda: collections.defaultdict(list))
cur = None
for line in open(sys.argv[1], errors='replace'):
    if line.startswith('### '):
        cur = line.split()[1]
        continue
    if cur is None: continue
    m = re.search(r'PERF\s*:\s*(\S+)\s+(.*)', line)
    if not m: continue
    tag, rest = m.group(1), m.group(2)
    mm = re.search(r'ms=([0-9.]+)', rest)
    if mm:
        data[tag][cur].append(float(mm.group(1)))

for tag in sorted(data):
    variants = data[tag]
    if 'base' not in variants: continue
    base_med = st.median(variants['base'])
    print(f"\nMETRIC {tag}")
    for v, vals in variants.items():
        med = st.median(vals)
        q = st.quantiles(vals, n=4) if len(vals) >= 4 else [min(vals), med, max(vals)]
        diff = med - base_med
        pct = 100.0 * (med / base_med - 1.0) if base_med > 0 else 0.0
        print(f"  {v:16s} n={len(vals):4d}  med={med:8.2f} ms (IQR {q[0]:7.2f}-{q[2]:7.2f}, max={max(vals):7.2f})  delta={diff:+8.2f} ms ({pct:+5.1f}%)")
PY

echo "Bench shard=$SHARD done, failed=$FAILED"
exit $((FAILED > 0))
