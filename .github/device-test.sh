#!/usr/bin/env bash
PREF_KEY=automationAllowSavedStops
# Acceptance test written from the contract. Needs PREF_KEY = the opt-in switch's preference key.
set -uo pipefail
adb(){ timeout 60 "$(type -P adb)" "$@"; }
P=bg.znestorov.sofbus24.main; A=content://$P.api/v1; O=device-out; mkdir -p $O
pass=0; fail=0
ok(){ pass=$((pass+1)); echo "PASS $1"; }
no(){ fail=$((fail+1)); echo "FAIL $1"; echo "$2" | head -5 | cut -c1-400 | sed 's/^/     /'; }
has(){ if grep -qE -- "$2" <<<"$3"; then ok "$1"; else no "$1" "$3"; fi; }
hasnt(){ if grep -qE -- "$2" <<<"$3"; then no "$1" "$3"; else ok "$1"; fi; }
q(){ adb shell "content query --uri '$A/$1'" 2>&1; }
crash(){ local c; c=$(adb logcat -d | grep -A12 'FATAL EXCEPTION'); if [ -z "$c" ]; then ok "no crash: $1"; else no "no crash: $1" "$c"; fi; adb logcat -c; }

adb root >/dev/null; sleep 3; adb wait-for-device
adb install -r apk/*.apk >/dev/null || exit 1
adb logcat -c; D=/data/data/$P

echo "== before the app was ever opened"
r=$(q 'arrivals?stop=0012'); echo "$r" | head -3 | cut -c1-400
has "explicit stop works before first launch, no opt-in" 'Row: 0' "$r"
for c in stop stop_name line type direction minutes time epoch_ms text; do has "column $c" "(^|[ ,])$c=" "$r"; done
has "stops lookup" 'stop_name=' "$(q 'stops?query=0012')"
crash "first contact"

echo "== inputs"
a=$(q 'arrivals?stop=12' | grep -oE ' stop=[0-9]+' | sort -u); has "12 equals 0012" '0*12$' "$a"
l=$(grep -oE ' line=[^,]+' <<<"$r" | head -1 | cut -d= -f2)
f=$(q "arrivals?stop=0012&line=$l"); has "line filter returns rows ($l)" 'Row: 0' "$f"
[ "$(grep -oE ' line=[^,]+' <<<"$f" | sort -u | wc -l)" = 1 ] && ok "line filter is exact" || no "line filter is exact" "$f"
m=$(grep -oE ' minutes=[0-9]+' <<<"$r" | cut -d= -f2); [ "$m" = "$(sort -n <<<"$m")" ] && ok "soonest first" || no "soonest first" "$m"
[ "$(q 'arrivals?stop=0012&limit=1' | grep -c '^Row')" = 1 ] && ok "limit=1" || no "limit=1" ""
for u in 'arrivals?stop=99999' 'arrivals?stop=abc' 'arrivals?stop=' 'arrivals?stop=0012&limit=-1' 'arrivals?stop=0012&type=plane' "arrivals?stop=1'%20OR%201=1" 'nonsense' 'stops'; do
  hasnt "no rows, no exception: $u" 'Row: |Exception|Error while' "$(q "$u")"; done
crash "bad input"

echo "== privacy gate"
for u in saved arrivals 'arrivals?line=6'; do hasnt "gated while off: $u" 'Row: ' "$(q "$u")"; done
adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 10
adb shell am force-stop $P
adb shell "ls $D/databases" | tr '\n' ' '; echo
F=$D/databases/favourites.db; U=$(adb shell stat -c %U $D | tr -d '\r')
adb shell "sqlite3 $F \"CREATE TABLE IF NOT EXISTS favourites(id INTEGER PRIMARY KEY,name TEXT NOT NULL,latitude TEXT NOT NULL,longitude TEXT NOT NULL,codeo TEXT NOT NULL,date_added TEXT NOT NULL,date_last_access TEXT NOT NULL,usage_count INTEGER NOT NULL,position INTEGER NOT NULL); PRAGMA user_version=3; INSERT OR REPLACE INTO favourites VALUES(12,'Тест','42.7','23.3','','2026-01-01','2026-01-01',1,1),(1287,'Втора','42.7','23.3','','2026-01-01','2026-01-01',1,2);\"; chown $U:$U $F*; restorecon $F*"
hasnt "gated with saved stops present" 'Row: ' "$(q saved)"
X=$D/shared_prefs/${P}_preferences.xml
adb shell "am force-stop $P; mkdir -p $D/shared_prefs; [ -f $X ] || echo '<map></map>' > $X; sed -i 's#<map */>#<map></map>#; /name=\"$PREF_KEY\"/d; s#</map>#<boolean name=\"$PREF_KEY\" value=\"true\" /></map>#' $X; chown -R $U:$U $D/shared_prefs; restorecon -R $D/shared_prefs"
s=$(q saved); echo "$s" | cut -c1-300
[ "$(grep -c '^Row' <<<"$s")" = 2 ] && ok "saved lists both stops" || no "saved lists both stops" "$s"
has "arrivals at all saved stops" 'Row: 0' "$(q arrivals)"
has "my line at saved stops" "line=$l" "$(q "arrivals?line=$l")"
[ "$(adb shell "sqlite3 $F 'select count(*) from favourites'" | tr -d '\r')" = 2 ] && ok "favourites intact" || no "favourites intact" ""
crash "saved stops"

echo "== deep links"
link(){ adb shell am force-stop $P; adb shell "am start -W -a android.intent.action.VIEW -d '$1'" 2>&1 | grep -E 'Activity|Error'; sleep 7; adb exec-out screencap -p > "$O/$2.png"; adb shell dumpsys activity activities | grep -m1 -E 'ResumedActivity'; }
has "link opens arrivals" 'VirtualBoardsTime' "$(link 'sofbus24://stop/0012' link-stop)"
has "link with line opens arrivals" 'VirtualBoardsTime' "$(link 'sofbus24://stop/0012?line=6' link-line)"
link 'sofbus24://stop/abc' link-bad; link 'sofbus24://stop/' link-empty; link 'sofbus24://stop/99999' link-unknown
crash "deep links"

echo "== plugin and AppFunctions"
has "Locale plugin is discoverable" "$P" "$(adb shell cmd package query-activities --brief -a com.twofortyfouram.locale.intent.action.EDIT_SETTING 2>&1)"
has "Locale receiver is discoverable" "$P" "$(adb shell cmd package query-receivers --brief -a com.twofortyfouram.locale.intent.action.FIRE_SETTING 2>&1)"
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 36 ]; then
  { adb shell cmd app_function list-app-functions --package $P; adb shell dumpsys app_function; } > $O/appfunctions.txt 2>&1; grep $P $O/appfunctions.txt | head -8 | cut -c1-200
  has "AppFunctions indexed" "$P" "$(cat $O/appfunctions.txt)"
fi
adb logcat -d > $O/logcat.txt
echo "TOTAL pass=$pass fail=$fail"
