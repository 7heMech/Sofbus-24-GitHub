#!/usr/bin/env bash
# Runs ThemeColorsTest with the application before and after the change
set -uo pipefail
BASE=f47f325eb2314cc437d1ea73aac8620e6723ba0e
FAILED=0
version() { git rm -rq --cached sofbus24/src/main sofbus24/src/test pagerSlidingTabStrip rollWheelPicker; rm -rf sofbus24/src/main sofbus24/src/test; git checkout -q "$1" -- sofbus24/src/main sofbus24/src/test pagerSlidingTabStrip rollWheelPicker; }
run() { # name, expected result
  echo "::group::$1"; local start=$SECONDS result=same
  for try in 1 2 3 4; do
    result=same
    THEME_COLORS=$1 ./gradlew :sofbus24:testDebugUnitTest --rerun --tests '*ThemeColorsTest' --console=plain > "$1.log" 2>&1 || result=different
    # Maven Central refuses too many requests at the same time
    grep -qE 'status code (429|5..)|Could not (GET|resolve)' "$1.log" || break
    echo "Maven Central is busy, try $try"; sleep $((try * 15))
  done
  python3 - "$1" <<'PY'
import glob, re, sys
import xml.etree.ElementTree as E
for path in glob.glob('sofbus24/build/test-results/testDebugUnitTest/*ThemeColorsTest.xml'):
    for case in E.parse(path).getroot().iter('testcase'):
        failure = case.find('failure')
        print(case.get('name'), case.get('time') + 's', 'FAILED' if failure is not None else 'passed')
        if failure is not None and sys.argv[1] != 'mutated': print((failure.get('message') or '')[:6000])
PY
  [ -d sofbus24/build/test-results/testDebugUnitTest ] || tail -60 "$1.log"
  echo "::endgroup::"
  if [ "$result" = "$2" ]; then echo "PASS: $1 is $2 ($((SECONDS - start)) s)"; else echo "FAIL: $1 is $result, not $2 ($((SECONDS - start)) s)"; FAILED=1; grep -E 'error:|e: |What went wrong' -A3 "$1.log" | head -40; fi
}
[ "$MODE" = look ] && { version HEAD; run before same; exit $FAILED; }
version $BASE; run before same
if [ "$MODE" = control ]; then
  run again same
  version HEAD; python3 .github/theme/mutate.py; run mutated different; python3 .github/theme/watched.py || FAILED=1
else
  version HEAD; run after same; python3 .github/theme/covered.py
fi
exit $FAILED
