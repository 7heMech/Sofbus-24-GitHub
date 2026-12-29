#!/usr/bin/env bash
# Builds the application before or after the change, together with the program that takes the pictures
set -euo pipefail
BASE=f47f325eb2314cc437d1ea73aac8620e6723ba0e
if [ "$VERSION" = before ]; then
  git rm -rq --cached sofbus24/src/main; rm -rf sofbus24/src/main; git checkout -q $BASE -- sofbus24/src/main
fi
[ "$VERSION" = mutated ] && python3 .github/theme/mutate.py
cp sofbus24/src/test/java/bg/znestorov/sofbus24/main/ThemeScreens.java sofbus24/src/androidTest/java/bg/znestorov/sofbus24/main/
sed -i 's/^        targetSdkVersion 36$/&\n        testInstrumentationRunner "bg.znestorov.sofbus24.main.ThemeScreenshots"/' sofbus24/build.gradle
grep -q testInstrumentationRunner sofbus24/build.gradle
# Maven Central refuses too many requests at the same time
for try in 1 2 3 4; do
  ./gradlew :sofbus24:assembleDebug :sofbus24:assembleDebugAndroidTest --console=plain 2>&1 | tee build.log && break
  grep -qE 'status code (429|5..)|Could not (GET|resolve)' build.log || exit 1
  sleep $((try * 15))
done
mkdir -p "apk/$VERSION"
cp sofbus24/build/outputs/apk/debug/*.apk "apk/$VERSION/app.apk"
cp sofbus24/build/outputs/apk/androidTest/debug/*.apk "apk/$VERSION/test.apk"
