#!/usr/bin/env bash
# The sources of one version, with a line in the log for the first frame of the home screen
set -euo pipefail
if [ "$1" != final ]; then
  git rm -rq sofbus24
  git checkout "$BASE" -- sofbus24
fi
git diff --stat "$BASE" -- sofbus24
VARIANT=$1 python3 - <<'PY'
import os
variant = os.environ['VARIANT']
P = 'sofbus24/src/main/java/bg/znestorov/sofbus24/'


def edit(path, *changes):
    text = open(path, encoding='utf-8').read()
    for old, new in changes:
        assert text.count(old) == 1, (path, text.count(old), old)
        text = text.replace(old, new)
    open(path, 'w', encoding='utf-8').write(text)


suffix = '' if variant == 'base' else "\n            applicationIdSuffix '.two'"
edit('sofbus24/build.gradle', ('    buildTypes {\n', '    buildTypes {\n        debug {\n            debuggable false\n            profileable true' + suffix + '\n        }\n'))
if variant != 'base':
    # Two installed applications can't declare the same permission
    path = 'sofbus24/src/main/AndroidManifest.xml'
    text = open(path, encoding='utf-8').read()
    open(path, 'w', encoding='utf-8').write(text.replace('main.permission.C2D_MESSAGE', 'main.two.permission.C2D_MESSAGE'))
edit(P + 'main/Sofbus24.java', ('        setContentView(R.layout.activity_sofbus24);\n', '        setContentView(R.layout.activity_sofbus24);\n'
     '        if (android.os.Build.VERSION.SDK_INT >= 29) getWindow().getDecorView().getViewTreeObserver().registerFrameCommitCallback(() -> android.util.Log.i("STARTED", "home"));\n'))
if variant == 'timed':
    BEGIN = 'long began = System.nanoTime();\n'
    END = 'android.util.Log.i("STARTED", "%s " + (System.nanoTime() - began) / 1000000.0);\n'
    edit(P + 'entity/GlobalEntity.java',
         ('        if (HmsUtils.isGms()) {\n', BEGIN + '        if (HmsUtils.isGms()) {\n'),
         ('            // Google Street View\n            isGoogleStreetViewAvailable = false;\n        }\n', '            // Google Street View\n            isGoogleStreetViewAvailable = false;\n        }\n' + END % 'gms'))
    edit(P + 'main/HomeScreenSelect.java',
         ('                MetroLoadStations.getInstance(context);\n', BEGIN + '                MetroLoadStations.getInstance(context);\n' + END % 'metro' + 'began = System.nanoTime();\n'),
         ('                DroidTransLoadInfo.getInstance(context);\n', '                DroidTransLoadInfo.getInstance(context);\n' + END % 'droidtrans'),
         ('            boolean isSofbus24DatabaseValid = Sofbus24DatabaseUtils\n                    .isSofbus24DatabaseValid(context);\n',
          BEGIN + '            boolean isSofbus24DatabaseValid = Sofbus24DatabaseUtils\n                    .isSofbus24DatabaseValid(context);\n' + END % 'database'),
         ('        setContentView(R.layout.activity_home_screen_select);\n', BEGIN + '        setContentView(R.layout.activity_home_screen_select);\n' + END % 'layout'))
PY
