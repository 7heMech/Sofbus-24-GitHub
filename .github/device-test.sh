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

SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
n(){ grep -c '^Row' <<<"$1"; }
echo "== parallel first contact"
for i in 1 2 3 4 5 6 7 8; do (q 'arrivals?stop=0012' > $O/par$i.txt) & done; wait
g=0; for i in 1 2 3 4 5 6 7 8; do grep -q 'Row: 0' $O/par$i.txt && g=$((g+1)); done
[ $g = 8 ] && ok "8 parallel cold queries" || no "8 parallel cold queries ($g ok)" "$(cat $O/par*.txt | grep -v Row)"
crash "parallel"
echo "== search"
for u in 'орлов' 'Орлов' 'ОРЛОВ' 'orlov' 'Orlov' '1287' '12' "o'"; do r=$(q "stops?query=$u"); echo "INFO query=$u rows=$(n "$r") $(head -1 <<<"$r" | cut -c1-110)"; done
has "lower case Cyrillic search" 'ОРЛОВ|Орлов|ORLOV|Orlov' "$(q 'stops?query=орлов')"
has "Latin search" 'ОРЛОВ|Орлов|ORLOV|Orlov' "$(q 'stops?query=orlov')"
crash "search"
echo "== metro"
M=$(q 'stops?query=сердика&type=metro' | grep -oE 'stop=[0-9]{6}' | head -1 | cut -d= -f2); r=$(q "arrivals?stop=$M"); echo "INFO metro stop=$M rows=$(n "$r")"; head -2 <<<"$r" | cut -c1-260
has "metro arrivals" 'type=metro' "$r"
echo "== saved stops and plugin"
adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 10; adb shell am force-stop $P
F=$D/databases/favourites.db; U=$(adb shell stat -c %U $D | tr -d '\r')
adb shell "sqlite3 $F \"CREATE TABLE IF NOT EXISTS favourites(id INTEGER PRIMARY KEY,name TEXT NOT NULL,latitude TEXT NOT NULL,longitude TEXT NOT NULL,codeo TEXT NOT NULL,date_added TEXT NOT NULL,date_last_access TEXT NOT NULL,usage_count INTEGER NOT NULL,position INTEGER NOT NULL); PRAGMA user_version=3; INSERT OR REPLACE INTO favourites VALUES(12,'Тест','42.7','23.3','','2026-01-01','2026-01-01',1,1),(1287,'Втора','42.7','23.3','','2026-01-01','2026-01-01',1,2);\"; chown $U:$U $F*; restorecon $F*"
X=$D/shared_prefs/${P}_preferences.xml
adb shell "am force-stop $P; mkdir -p $D/shared_prefs; [ -f $X ] || echo '<map></map>' > $X; sed -i 's#<map */>#<map></map>#; /name=\"$PREF_KEY\"/d; s#</map>#<boolean name=\"$PREF_KEY\" value=\"true\" /></map>#' $X; chown -R $U:$U $D/shared_prefs; restorecon -R $D/shared_prefs"

t0=$(date +%s%N); q arrivals >/dev/null; t1=$(date +%s%N); q arrivals >/dev/null; t2=$(date +%s%N)
echo "INFO saved arrivals cold $(((t1-t0)/1000000)) ms, repeated $(((t2-t1)/1000000)) ms"
adb shell am force-stop $P
R=$(adb shell cmd package query-receivers --brief -a com.twofortyfouram.locale.intent.action.FIRE_SETTING | grep -oE "$P/[A-Za-z0-9_.]+" | head -1); echo "INFO receiver $R"
b=$(adb shell "am broadcast --include-stopped-packages -a com.twofortyfouram.locale.intent.action.FIRE_SETTING -n $R" 2>&1); echo "$b" | tail -2 | cut -c1-300
has "plugin answers with the app stopped" 'result=-1' "$b"
crash "plugin"
if [ "$SDK" -ge 34 ]; then
  echo "== hostile completion intent"
  adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8; adb logcat -c
  T=net.dinglisch.android.tasker
  C="intent:#Intent;S.$T.EXTRA_CALL_SERVICE_PACKAGE=$P;S.$T.EXTRA_CALL_SERVICE=bg.znestorov.sofbus24.main.GcmMessageHandler;B.$T.EXTRA_CALL_SERVICE_FOREGROUND=false;end"
  adb shell "am broadcast --async -a com.twofortyfouram.locale.intent.action.FIRE_SETTING -n $R --es $T.extras.COMPLETION_INTENT '$C'" | tail -1
  sleep 9; adb logcat -d > $O/hostile.txt
  adb logcat -b events -d | grep GcmMessageHandler | tail -3 | cut -c1-200
  h=$( { cat $O/hostile.txt; adb logcat -b events -d; } | grep GcmMessageHandler)
  [ -z "$h" ] && ok "another app can't start a private service" || no "another app can't start a private service" "$h"
fi
echo "TOTAL pass=$pass fail=$fail"
