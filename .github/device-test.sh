#!/usr/bin/env bash
# Only checks that the test copy is installed next to the application and starts
mkdir -p device-out
P=bg.znestorov.sofbus24.main.widgettest; F=0
ok() { if grep -qE "$2" <<<"$3"; then echo "PASS: $1"; else echo "FAIL: $1"; echo "      got: ${3:0:300}"; F=$((F + 1)); fi; }
ok "installed" Success "$(adb install -r -g apk/sofbus24-debug.apk 2>&1)"
ok "stops from the database" 'count=[1-9]' "$(adb shell "content call --uri content://$P.api --method status --arg '/v1/stops?query=1287'" 2>&1)"
adb shell am start -W -n $P/bg.znestorov.sofbus24.main.HomeScreenSelect
sleep 12
adb exec-out screencap -p > device-out/start.png
ok "running" '[0-9]+' "$(adb shell pidof $P)"
ok "widget is available" 'widgettest.*ArrivalsWidget' "$(adb shell dumpsys appwidget | grep -i ArrivalsWidget)"
if adb logcat -d | grep -A15 'FATAL EXCEPTION'; then echo "FAIL: no crashes"; F=$((F + 1)); else echo "PASS: no crashes"; fi
echo "Failed checks: $F"; [ $F = 0 ]
