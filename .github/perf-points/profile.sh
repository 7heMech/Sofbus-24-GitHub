#!/usr/bin/env bash
set -uo pipefail
mkdir -p device-out
export PATH="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}/platform-tools:$PATH"
ADB=$(command -v adb)
adb() { timeout 60 "$ADB" "$@"; }

PKG=bg.znestorov.sofbus24.main
DATA=/data/data/$PKG
SHARD=${SHARD:-live-and-stop}
FAILED=0
UI=""
MOCK_PID=""

cleanup() {
  [ -n "$MOCK_PID" ] && kill "$MOCK_PID" 2>/dev/null || true
  adb logcat -d -s PERF:I > "device-out/perf-${SHARD}.log" || true
  adb logcat -d > "device-out/logcat-${SHARD}.txt" || true
}
trap cleanup EXIT

fail() { echo "FAIL: $1"; FAILED=$((FAILED + 1)); }
pass() { echo "PASS: $1"; }
shot() { adb exec-out screencap -p > "device-out/$1.png"; }
screen() { adb shell 'uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 && cat /data/local/tmp/ui.xml' 2>/dev/null; }
top_act() { adb shell dumpsys activity activities | grep -E 'mResumedActivity|ResumedActivity:' | head -2; }

wait_top() {
  local pat="$1" deadline=$((SECONDS + ${2:-15}))
  while :; do
    TOP=$(top_act)
    grep -qE -- "$pat" <<<"$TOP" && return 0
    [ "$SECONDS" -ge "$deadline" ] && return 1
    sleep 0.3
  done
}

wait_screen() {
  local pat="$1" deadline=$((SECONDS + ${2:-15}))
  while :; do
    UI=$(screen)
    grep -qE -- "$pat" <<<"$UI" && return 0
    [ "$SECONDS" -ge "$deadline" ] && return 1
    sleep 0.5
  done
}

tap() {
  local pat="$1" tries="${2:-6}" post="${3:-0.5}" xy="" i ui
  for i in $(seq 1 "$tries"); do
    ui=$(screen)
    xy=$(grep -oE '<node [^>]*>' <<<"$ui" | grep -E -- "$pat" | head -1 | grep -oE 'bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
    [ -n "$xy" ] && break
    [ "$i" -lt "$tries" ] && sleep 0.7
  done
  [ -n "$xy" ] || { fail "tap not found: $pat"; return 1; }
  set -- $xy
  adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2))
  [ "$post" != "0" ] && sleep "$post"
  return 0
}

# Tap tab index 0, 1, or 2 inside sofbus24_tabs (tabs have icons only, no text!)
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
  sleep 0.8
}

# Sign all APKs with a single key and verify md5sum on device after every install
TOOLS=$(ls -d "${ANDROID_HOME:-$ANDROID_SDK_ROOT}"/build-tools/* | sort -V | tail -1)
keytool -genkeypair -keystore key -storepass android -alias a -keyalg RSA -dname CN=test 2>/dev/null
for f in apk/*.apk; do
  "$TOOLS/apksigner" sign --ks key --ks-pass pass:android "$f" || exit 1
done

install_apk() {
  local f="apk/$1.apk"
  adb install -r "$f" > /dev/null || { sleep 2; adb install -r "$f"; } || exit 1
  local installed=$(adb shell "md5sum \$(pm path $PKG | cut -d: -f2)" | cut -d' ' -f1)
  local expected=$(md5sum < "$f" | cut -d' ' -f1)
  [ "$installed" = "$expected" ] || { echo "ERROR: $1 md5 mismatch ($installed != $expected)"; exit 1; }
  echo "Installed & verified $1 ($expected)"
}

setup_app_data() {
  local lang="${1:-bg}" include_updates="${2:-1}"
  adb shell am force-stop $PKG
  python3 - "$lang" "$include_updates" <<'PY'
import sqlite3, sys
lang, inc_upd = sys.argv[1], sys.argv[2] == '1'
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
    <string name="appLanguage">{lang}</string>
    <boolean name="vehicleExtras" value="true" />
    <boolean name="automaticUpdate" value="{'true' if not inc_upd else 'false'}" />
</map>
""")
# 50 realistic history entries
lines = ["<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <int name=\"next_search_number\" value=\"1\" />\n"]
for i in range(1, 51):
    day = 1 + (i % 27)
    lines.append(f'    <string name="value_{i}">ПЛ. ОРЛОВ МОСТ ({1000+i})</string>\n')
    lines.append(f'    <string name="date_{i}">{day:02d}.12.2026, {10 + (i%12):02d}:{i%60:02d}:00</string>\n')
    lines.append(f'    <string name="type_{i}">BTT</string>\n')
lines.append("</map>\n")
open('search_history.xml', 'w').write(''.join(lines))
PY
  adb push favourites.db home_screen.xml prefs.xml search_history.xml /data/local/tmp/ > /dev/null
  adb shell "mkdir -p $DATA/shared_prefs $DATA/databases
    cp /data/local/tmp/home_screen.xml $DATA/shared_prefs/
    cp /data/local/tmp/prefs.xml $DATA/shared_prefs/${PKG}_preferences.xml
    cp /data/local/tmp/search_history.xml $DATA/shared_prefs/search_history.xml
    cp /data/local/tmp/favourites.db $DATA/databases/
    rm -f $DATA/databases/favourites.db-journal $DATA/databases/favourites.db-wal $DATA/databases/favourites.db-shm
    rm -f $DATA/shared_prefs/application_update.xml
    U=\$(stat -c %u $DATA); chown -R \$U:\$U $DATA/shared_prefs $DATA/databases; restorecon -R $DATA"
}

launch_home() {
  adb shell am force-stop $PKG; sleep 0.5
  adb shell am start -n $PKG/.HomeScreenSelect > /dev/null
  wait_top '\.Sofbus24' 25 || { fail "Sofbus24 did not open"; return 1; }
  wait_screen 'favourites_search' 15 || { fail "Favourites tab not visible"; return 1; }
  return 0
}

# Initial setup + root + permissions
install_apk local
adb root > /dev/null; sleep 2; "$ADB" wait-for-device; sleep 1
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do adb shell pm grant $PKG android.permission.$p; done
adb logcat -G 16M
adb logcat -c

if [ "$SHARD" = "live-and-stop" ]; then
  echo "========== SHARD 1: LIVE SITE CHECK + STOP OPEN/REFRESH/RETURN + MEMINFO =========="

  # Part 1: Real sofiatraffic.bg + Street View check (3 requests only!)
  install_apk live
  setup_app_data bg 1
  launch_home
  sleep 2
  shot 01-home-favourites
  adb logcat -c

  echo "--- Live cold cookie fetch + stop 2327 ---"
  tap 'text="ХОТЕЛ ПЛИСКА"' 6 0.2
  if wait_top 'VirtualBoardsTime' 20; then
    sleep 2; shot 02-live-stop-2327
    pass "live stop 2327 opened"
    echo "--- Live warm cookie refresh ---"
    tap 'action_vb_time_refresh' 5 0.2
    sleep 4; shot 03-live-refresh-2327
  else
    shot 02-live-stop-2327-fail
    echo "NOTE: live stop 2327 did not open (night/site empty or error)"
  fi
  adb logcat -d -s PERF:I | tee device-out/perf-live-online.log

  echo "--- Live offline tap check ---"
  adb shell input keyevent KEYCODE_BACK; sleep 1
  adb shell 'svc wifi disable; svc data disable'; sleep 2
  adb logcat -c
  tap 'text="ПЛ. ОРЛОВ МОСТ"' 6 3
  adb logcat -d -s PERF:I | tee device-out/perf-live-offline.log
  adb shell 'svc wifi enable; svc data enable'; sleep 4

  # Part 2: Switch to local mock server for deterministic 15-line stop measurements
  install_apk local
  setup_app_data bg 1
  python3 .github/perf-points/mock_server.py --port 18080 --log device-out/mock_server.log &
  MOCK_PID=$!
  sleep 1
  adb reverse tcp:18080 tcp:18080

  launch_home
  sleep 2
  adb shell dumpsys meminfo $PKG > device-out/meminfo-01-after-start.txt

  echo "--- 5x local stop open (2327, 15 lines), refresh, return to favourites ---"
  adb logcat -c
  for iter in 1 2 3 4 5; do
    if [ "$iter" = 3 ]; then
      # Sampled ART trace of opening stop 2327
      adb shell am profile start --sampling 250 $PKG /data/local/tmp/open-stop.trace
    fi
    tap 'text="ХОТЕЛ ПЛИСКА"' 6 0.2 || break
    wait_top 'VirtualBoardsTime' 15 || { fail "local stop $iter did not open"; break; }
    wait_screen 'vb_time_item_vehicle_caption' 10 || { fail "arrivals rows missing iter $iter"; break; }
    if [ "$iter" = 3 ]; then
      sleep 0.5
      adb shell am profile stop $PKG; sleep 2
      adb pull /data/local/tmp/open-stop.trace device-out/ || true
    fi
    [ "$iter" = 1 ] && { sleep 1; shot 04-local-stop-2327; }

    # Scroll VirtualBoardsTime list & capture gfxinfo on iter 1
    if [ "$iter" = 1 ]; then
      adb shell dumpsys gfxinfo $PKG reset > /dev/null
      for _ in 1 2 3; do adb shell input swipe 540 1900 540 700 220; sleep 0.4; done
      adb shell dumpsys gfxinfo $PKG > device-out/gfxinfo-vb-time.txt
      adb shell input swipe 540 700 540 1900 220; sleep 0.4
    fi

    # Refresh arrivals via toolbar button
    tap 'action_vb_time_refresh' 5 1.5
    [ "$iter" = 1 ] && shot 05-local-after-refresh

    # Return to Favourites
    adb shell input keyevent KEYCODE_BACK
    wait_top '\.Sofbus24' 10 || { fail "return to Sofbus24 failed iter $iter"; break; }
    sleep 0.8
  done
  pass "5x local stop open/refresh/return completed"
  adb logcat -d -s PERF:I | tee device-out/perf-local-stop.log

  # Check meminfo after 5 stop opens & returns
  adb shell dumpsys meminfo $PKG > device-out/meminfo-02-after-5-stops.txt

  # Part 3: Remove 1 favourite to demonstrate open()/open() dbCounter leak + DATABASES count
  echo "--- Remove favourite to verify open()/open() dbCounter leak ---"
  adb logcat -c
  tap 'favourites_item_settings' 5 0.6
  shot 06-fav-context-menu
  tap 'text="Премахни"|text="Remove"' 5 0.6
  shot 07-fav-remove-dialog
  tap 'text="Да"|text="Yes"|resource-id="android:id/button1"' 5 1.0
  adb logcat -d -s PERF:I | tee device-out/perf-remove-fav.log
  adb shell dumpsys meminfo $PKG > device-out/meminfo-03-after-remove-fav.txt

  # Part 4: CheckForUpdatesAsync blocking RetrieveVirtualBoardsApi on SERIAL_EXECUTOR
  echo "--- CheckForUpdatesAsync blocking arrivals on SERIAL_EXECUTOR ---"
  kill "$MOCK_PID" 2>/dev/null || true
  python3 .github/perf-points/mock_server.py --port 18080 --config-delay 2.5 --log device-out/mock_server_upd.log &
  MOCK_PID=$!
  sleep 1
  setup_app_data bg 0
  adb logcat -c
  launch_home
  tap 'text="ХОТЕЛ ПЛИСКА"' 6 0.2
  wait_top 'VirtualBoardsTime' 20 || fail "stop after slow update failed"
  adb logcat -d -s PERF:I | tee device-out/perf-serial-blocking.log

elif [ "$SHARD" = "lists-search-map" ]; then
  echo "========== SHARD 2: SEARCH, SCHEDULE, CLOSEST LIST/MAP, DROIDTRANS, HISTORY, BATTERY =========="

  install_apk local
  setup_app_data bg 1
  python3 .github/perf-points/mock_server.py --port 18080 --log device-out/mock_server.log &
  MOCK_PID=$!
  sleep 1
  adb reverse tcp:18080 tcp:18080

  # Set mock GPS location to Orlov Most, Sofia
  adb emu geo fix 23.3389 42.6893 || true
  sleep 1

  launch_home
  sleep 1

  # --- 1. Search tab (Tab 1) ---
  echo "--- Search tab: query & scroll 300 results ---"
  adb logcat -c
  tap_home_tab 1
  wait_screen 'vb_search' 10 || fail "Search tab did not open"
  shot 10-search-tab
  # Test Latin query 'orlov' and '1287' and broad query 'ul' (many results)
  tap 'vb_search' 5 0.3
  adb shell input text "orlov"
  adb shell input keyevent KEYCODE_ENTER
  sleep 1.5; shot 11-search-orlov
  tap 'vb_search' 5 0.3
  # Clear and search 'ul' (should return many stations with УЛ.)
  adb shell input keyevent KEYCODE_MOVE_END
  for _ in 1 2 3 4 5 6; do adb shell input keyevent KEYCODE_DEL; done
  adb shell input text "ul."
  adb shell input keyevent KEYCODE_ENTER
  wait_screen 'vb_item_station_name' 10 || fail "Search 'ul.' returned no rows"
  shot 12-search-ul
  adb shell dumpsys gfxinfo $PKG reset > /dev/null
  for _ in 1 2 3 4 5 6; do adb shell input swipe 540 1900 540 500 200; sleep 0.35; done
  adb shell dumpsys gfxinfo $PKG > device-out/gfxinfo-search-scroll.txt
  adb logcat -d -s PERF:I | tee device-out/perf-search.log

  # --- 2. Schedule tab (Tab 2) + PublicTransport ---
  echo "--- Schedule tab: filter, tap line, scroll route stops ---"
  adb logcat -c
  tap_home_tab 2
  wait_screen 'schedule_vehicle_search' 10 || fail "Schedule tab did not open"
  shot 13-schedule-tab
  # Tap bus row (e.g., first visible bus)
  tap 'schedule_item_vehicle_caption' 5 0.5
  wait_screen 'text="Изберете посока"|text="Choose direction"|resource-id="android:id/text1"' 10 || fail "ChooseDirectionDialog did not open"
  shot 14-choose-direction
  tap 'resource-id="android:id/text1"' 5 0.5
  wait_top 'PublicTransport' 10 || fail "PublicTransport did not open"
  wait_screen 'pt_item_station_name' 10 || fail "PublicTransport rows missing"
  shot 15-public-transport
  adb shell dumpsys gfxinfo $PKG reset > /dev/null
  for _ in 1 2 3 4; do adb shell input swipe 540 1900 540 500 200; sleep 0.35; done
  adb shell dumpsys gfxinfo $PKG > device-out/gfxinfo-pt-scroll.txt
  # Filter while typing in PublicTransport
  tap 'pt_search' 5 0.3
  for ch in o r l o v; do adb shell input text "$ch"; sleep 0.35; done
  shot 16-pt-filtered
  adb shell input keyevent KEYCODE_BACK; sleep 0.5
  adb shell input keyevent KEYCODE_BACK
  wait_top '\.Sofbus24' 10 || true
  adb logcat -d -s PERF:I | tee device-out/perf-schedule.log

  # --- 3. Closest Stations List (via Nav Drawer -> RetrieveCurrentLocation + typing + scroll) ---
  echo "--- Closest Stations List: location wait, typing each letter, endless scroll ---"
  adb logcat -c
  # Open drawer via top-left home button / swipe from left edge
  adb shell input swipe 10 1000 700 1000 250; sleep 0.8
  shot 17-nav-drawer
  tap 'text="Най-близки спирки"|text="Closest stations"' 5 0.3
  # Feed a fresh GPS fix after 1s OR see how long RetrieveCurrentLocation takes without moving!
  if wait_top 'ClosestStationsList' 14; then
    pass "ClosestStationsList opened"
  else
    shot 18-cs-list-wait-fail
    fail "ClosestStationsList did not open from drawer"
    # Fallback direct launch with Sofia center so we still profile typing & scroll!
    adb shell am start -n $PKG/.ClosestStationsList > /dev/null || true
  fi
  if wait_screen 'cs_list_search' 10; then
    sleep 1; shot 19-cs-list
    # Type 5 letters ONE BY ONE into cs_list_search (each triggers main-thread full scan!)
    adb shell dumpsys gfxinfo $PKG reset > /dev/null
    tap 'cs_list_search' 5 0.3
    for ch in o r l o v; do
      adb shell input text "$ch"
      sleep 0.6
    done
    shot 20-cs-list-typed
    adb shell dumpsys gfxinfo $PKG > device-out/gfxinfo-cs-typing.txt
    # Clear search & scroll endless list 8 pages
    for _ in 1 2 3 4 5 6; do adb shell input keyevent KEYCODE_DEL; sleep 0.1; done
    sleep 1
    adb shell input keyevent KEYCODE_BACK; sleep 0.4  # hide keyboard
    adb shell dumpsys gfxinfo $PKG reset > /dev/null
    for _ in 1 2 3 4 5 6 7 8; do adb shell input swipe 540 1900 540 500 200; sleep 0.45; done
    shot 21-cs-list-scrolled
    adb shell dumpsys gfxinfo $PKG > device-out/gfxinfo-cs-scroll.txt
    adb shell input keyevent KEYCODE_BACK
    wait_top '\.Sofbus24' 10 || true
  fi
  adb logcat -d -s PERF:I | tee device-out/perf-cs-list.log

  # --- 4. Closest Stations Map (from toolbar -> RetrieveCurrentLocation + 3s wait + markers) ---
  echo "--- Closest Stations Map ---"
  adb logcat -c
  tap 'action_closest_stations_map' 5 0.3
  wait_top 'ClosestStationsMap' 14 || fail "ClosestStationsMap did not open"
  sleep 5
  shot 22-cs-map-initial
  # Tap map 3 times in different spots to see marker accumulation & main-thread stalls
  adb shell input tap 400 1000; sleep 1.5
  adb shell input tap 700 1200; sleep 1.5
  adb shell input tap 540 1400; sleep 1.5
  shot 23-cs-map-after-taps
  adb shell input keyevent KEYCODE_BACK
  wait_top '\.Sofbus24' 10 || true
  adb logcat -d -s PERF:I | tee device-out/perf-cs-map.log

  # --- 5. DroidTrans ---
  echo "--- DroidTrans ---"
  adb logcat -c
  tap 'action_droidtrans' 5 0.3
  wait_top 'DroidTrans' 14 || fail "DroidTrans did not open"
  sleep 1.5; shot 24-droidtrans
  adb shell input keyevent KEYCODE_BACK
  wait_top '\.Sofbus24' 10 || true
  adb logcat -d -s PERF:I | tee device-out/perf-droidtrans.log

  # --- 6. History (50 entries) ---
  echo "--- History (50 entries) ---"
  adb logcat -c
  adb shell am start -n $PKG/.History > /dev/null
  wait_top '\.History' 10 || fail "History did not open"
  sleep 1.5; shot 25-history
  adb shell input keyevent KEYCODE_BACK
  adb logcat -d -s PERF:I | tee device-out/perf-history.log

  # --- 7. English mode search / favourites check ---
  echo "--- Quick English mode check (TranslatorCyrillicToLatin) ---"
  setup_app_data en 1
  adb logcat -c
  launch_home
  sleep 1
  tap_home_tab 1
  wait_screen 'vb_search' 10 || true
  tap 'vb_search' 5 0.3
  adb shell input text "ul."
  adb shell input keyevent KEYCODE_ENTER
  sleep 1.5
  adb logcat -d -s PERF:I | tee device-out/perf-english.log

  # --- 8. Background / Battery / Memory check ---
  echo "--- Background location / alarm / meminfo check ---"
  adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell dumpsys location | grep -A3 -B1 "$PKG" > device-out/bg-location.txt || true
  adb shell dumpsys alarm | grep -A2 -B1 "$PKG" > device-out/bg-alarm.txt || true
  adb shell dumpsys meminfo $PKG > device-out/meminfo-bg-end.txt || true
fi

# Print concise summary right in the job log
python3 - <<'PY'
import glob, re, statistics as st, collections
for path in sorted(glob.glob('device-out/perf-*.log')):
    print(f"\n=== {path} ===")
    by_tag = collections.defaultdict(list)
    events = []
    for line in open(path, errors='replace'):
        m = re.search(r'PERF\s*:\s*(\S+)\s+(.*)', line)
        if not m: continue
        tag, rest = m.group(1), m.group(2).strip()
        mm = re.search(r'ms=([0-9.]+)', rest)
        if mm:
            by_tag[tag].append((float(mm.group(1)), rest))
        else:
            events.append((tag, rest))
    for tag, vals in by_tag.items():
        nums = [v[0] for v in vals]
        med = st.median(nums)
        mx = max(nums)
        tot = sum(nums)
        sample = vals[0][1]
        print(f"  {tag:28s} n={len(nums):4d}  med={med:8.2f} ms  max={mx:8.2f} ms  sum={tot:8.1f} ms   eg: {sample[:70]}")
    for tag, rest in events[:25]:
        print(f"  EVENT {tag:24s} {rest}")
for path in sorted(glob.glob('device-out/gfxinfo-*.txt')):
    print(f"\n=== {path} ===")
    for line in open(path, errors='replace'):
        if re.search(r'Total frames rendered|Janky frames|50th percentile|90th percentile|95th percentile|99th percentile', line):
            print(" ", line.strip())
PY

echo "Profile done, failed=$FAILED"
exit 0
