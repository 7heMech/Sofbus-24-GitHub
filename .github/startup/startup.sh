#!/usr/bin/env bash
# Measures the cold start of each APK from ./apk, from the tap on the icon to the home screen
set -uo pipefail
mkdir -p device-out
export PATH="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}/platform-tools:$PATH"
ADB=$(command -v adb)
adb() { timeout 90 "$ADB" "$@"; }
PKG=bg.znestorov.sofbus24.main
DATA=/data/data/$PKG
VARIANTS=${VARIANTS:-base libs loading tabs r8 all}
ROUNDS=${ROUNDS:-6} STARTS=${STARTS:-5}
LOG=device-out/starts.txt; : > $LOG

ls -l apk/*.apk
# Each APK is built in its own job, so sign all of them with the same key
TOOLS=$(ls -d "${ANDROID_HOME:-$ANDROID_SDK_ROOT}"/build-tools/* | sort -V | tail -1)
keytool -genkeypair -keystore key -storepass android -alias a -keyalg RSA -dname CN=test 2>/dev/null
for variant in $VARIANTS; do
  "$TOOLS/apksigner" sign --ks key --ks-pass pass:android "apk/$variant.apk" || exit 1
done

install_apk() {
  adb install -r "apk/$1.apk" > /dev/null || { sleep 3; adb install -r "apk/$1.apk"; } || exit 1
  # Is it really this one?
  local installed=$(adb shell "md5sum \$(pm path $PKG | cut -d: -f2)" | cut -d' ' -f1)
  [ "$installed" = "$(md5sum < "apk/$1.apk" | cut -d' ' -f1)" ] || { echo "ERROR: $1 isn't installed"; exit 1; }
}
start_app() { # name of the variant, or empty to skip the result
  local i log since
  adb shell am force-stop $PKG; sleep 1
  since=$(adb shell date +%s.%N | cut -c1-14)
  adb shell am start -n $PKG/.HomeScreenSelect ${2:-} > /dev/null
  for i in $(seq 1 60); do
    log=$(adb logcat -d -v epoch -T "$since" -s ActivityTaskManager:I | grep -E 'START u0|Displayed')
    grep -qE 'Displayed .*\.Sofbus24( |:)' <<<"$log" && break
    sleep 0.3
  done
  [ -n "$1" ] && { echo "### $1"; echo "$log"; } >> $LOG
  sleep 1
}

install_apk base || exit 1
adb root > /dev/null; sleep 2; "$ADB" wait-for-device; sleep 1
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do adb shell pm grant $PKG android.permission.$p; done
python3 - <<'PY'
import sqlite3
db = sqlite3.connect('favourites.db')
db.execute('CREATE TABLE favourites (id INTEGER PRIMARY KEY, name TEXT NOT NULL, latitude TEXT NOT NULL, longitude TEXT NOT NULL, codeo TEXT NOT NULL, date_added TEXT NOT NULL, date_last_access TEXT NOT NULL, usage_count INTEGER NOT NULL, position INTEGER NOT NULL)')
for i, stop in enumerate(['1287', '0012', '6824', '1288', '2327', '0764', '0001', '0400', '1000', '1700']):
    db.execute('INSERT INTO favourites VALUES (?,?,?,?,?,?,?,?,?)', (int(stop), 'ЛЮБИМА %s' % stop, '42.7', '23.3', '', '', '', 0, i + 1))
db.execute('PRAGMA user_version = 3')
db.commit()
open('home_screen.xml', 'w').write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n    <int name=\"user_choice\" value=\"0\" />\n</map>\n")
PY
adb push favourites.db home_screen.xml /data/local/tmp/ > /dev/null
adb shell "mkdir -p $DATA/shared_prefs $DATA/databases; cp /data/local/tmp/home_screen.xml $DATA/shared_prefs/; cp /data/local/tmp/favourites.db $DATA/databases/
  U=\$(stat -c %u $DATA); chown -R \$U:\$U $DATA/shared_prefs $DATA/databases; restorecon -R $DATA; ls -lZ $DATA/shared_prefs $DATA/databases"

# The first start copies the database and looks for updates, so it isn't measured
start_app ""; sleep 20; adb exec-out screencap -p > device-out/first.png
for round in $(seq 1 $ROUNDS); do
  for variant in $VARIANTS; do
    [ -f apk/$variant.apk ] || continue
    install_apk $variant
    start_app ""; sleep 1
    [ $round = 1 ] && adb exec-out screencap -p > device-out/$variant.png
    # The first round is only to warm up
    for _ in $(seq 1 $STARTS); do start_app "$([ $round -gt 1 ] && echo $variant)"; done
  done
done

# Where the time goes
for variant in $VARIANTS; do
  [[ $VARIANTS = *all ]] || break
  install_apk $variant; start_app ""
  start_app "" "--start-profiler /data/local/tmp/$variant.trace --sampling 500"
  sleep 3; adb shell am profile stop $PKG; sleep 4
  adb pull /data/local/tmp/$variant.trace device-out/ || true
done

python3 - $LOG <<'PY'
import re, statistics as st, sys
result, name, start = {}, None, None
for line in open(sys.argv[1], errors='replace'):
    if line.startswith('### '):
        name, start = line[4:].strip(), None
        continue
    if not re.match(r'\s*[0-9.]+ ', line):
        continue
    now = float(re.match(r'\s*([0-9.]+)', line).group(1))
    if 'START u0' in line and 'HomeScreenSelect' in line and start is None:
        start = now
    elif re.search(r'Displayed .*\.Sofbus24[ :]', line) and start:
        result.setdefault(name, []).append((now - start) * 1000)
base = st.median(result['base'])
for name, times in result.items():
    q = st.quantiles(times, n=4)
    print('RESULT %-8s n=%d median=%4.0f ms (middle half %4.0f-%4.0f) change=%+5.0f ms %+3.0f%%' % (name, len(times), st.median(times), q[0], q[2], st.median(times) - base, 100 * (st.median(times) / base - 1)))
PY
