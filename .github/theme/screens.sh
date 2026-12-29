#!/usr/bin/env bash
# Takes pictures of the same screens before and after the change, and once more before it as a control
set -uo pipefail
PKG=bg.znestorov.sofbus24.main; THEMES=${THEMES:-Light Dark}; RUNS=${RUNS:-before after again}
ADB=$(command -v adb); adb() { timeout 600 "$ADB" "$@"; }
adb shell 'settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0
settings put global auto_time 0; settings put global auto_time_zone 0; settings put global hide_error_dialogs 1; settings put secure show_ime_with_hard_keyboard 0
settings put system screen_off_timeout 1800000; settings put system font_scale 1.0; setprop persist.sys.timezone Europe/Sofia; svc wifi disable; svc data disable
settings put secure location_mode 0; svc power stayon true; wm dismiss-keyguard; input keyevent 82
for i in $(ime list -s); do ime disable $i; done
settings put global sysui_demo_allowed 1' > /dev/null 2>&1
demo() { for c in 'enter' 'clock -e hhmm 1200' 'battery -e level 100 -e plugged false' 'network -e wifi hide -e mobile hide -e airplane hide' 'notifications -e visible false'; do adb shell "am broadcast -a com.android.systemui.demo -e command $c" > /dev/null 2>&1; done; }
SDK_INT=$(adb shell getprop ro.build.version.sdk | tr -d '\r'); FLAGS=; [ "$SDK_INT" -ge 28 ] && FLAGS=--no-hidden-api-checks
echo "Android API $SDK_INT, $(adb shell wm size | tr -d '\r'), $(adb shell wm density | tr -d '\r')"

take() { # run, theme, screens, try
  local app=$1; [ "$app" = again ] && app=before
  # The application first shows the screens in the light theme and then changes it without a restart
  local warmup=; [ "$app" = warm ] && app=after && warmup='-e warmup Light'
  adb uninstall $PKG.test > /dev/null 2>&1; adb uninstall $PKG > /dev/null 2>&1
  adb install -r -g "apk/$app/app.apk" > /dev/null || adb install -r -g "apk/$app/app.apk" || return 1
  adb install -r "apk/$app/test.apk" > /dev/null || return 1
  adb shell cmd package compile -m speed -f $PKG > /dev/null 2>&1
  demo
  local out=out/$4/$1/$2; mkdir -p "$out"
  adb shell "am instrument -w -r $FLAGS $warmup -e theme $2 ${3:+-e screens $3} $PKG.test/$PKG.ThemeScreenshots" | tr -d '\r' | sed 's/.*stream=//' > "$out/log.txt"
  grep -E 'ERROR|crash|Error' "$out/log.txt" | cut -c1-500 | head -20
  adb pull "/data/data/$PKG/files/shots/." "$out" > /dev/null
  echo "  try $4: $1 $2, $(ls "$out" | grep -vc "@\|log") screens ($SECONDS s)"
}

FAILED=0
for theme in $THEMES; do
  screens=
  for try in 1 2 3 4 5 6; do
    for run in $RUNS; do take "$run" "$theme" "$([ "$screens" = all ] || echo "$screens")" "$try"; done
    python3 .github/theme/pictures.py "$theme" "$try" $RUNS || echo all > left.txt; screens=$(cat left.txt)
    [ -z "$screens" ] || [[ $RUNS = *mutated* ]] && break
  done
  [ -n "$screens" ] && FAILED=1
done
# This control has to find differences
[[ $RUNS = *mutated* ]] && FAILED=$(cat unnoticed.txt || echo 1)
adb logcat -d | grep -A12 'FATAL EXCEPTION' | cut -c1-200 | head -40
exit $FAILED
