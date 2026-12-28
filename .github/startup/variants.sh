#!/usr/bin/env bash
# The sources of one variant: "final" is this branch, the others are the last version of the author
set -euo pipefail
if [ "$1" != final ]; then
  git rm -rq sofbus24
  git checkout "$BASE" -- sofbus24
fi
git diff --stat "$BASE" -- sofbus24
# As fast as a release, but not signed with its key
python3 - <<'PY'
path = 'sofbus24/build.gradle'
text = open(path, encoding='utf-8').read()
assert text.count('    buildTypes {\n') == 1
open(path, 'w', encoding='utf-8').write(text.replace('    buildTypes {\n', '    buildTypes {\n        debug {\n            debuggable false\n            profileable true\n        }\n'))
PY
