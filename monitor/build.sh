#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-"$PWD/tools/jdk"}
export GRADLE_USER_HOME=${GRADLE_USER_HOME:-"$PWD/tools/gradle-home"}
export PATH="$JAVA_HOME/bin:$PWD/tools/android-15:$PATH"
if [[ ! -f dist/colab.aar ]]; then
  echo 'Place the universal v2.0.0 colab.aar in dist/ first or run bash build.sh.' >&2
  exit 1
fi
./gradlew :monitor:assembleRelease :monitor:lintRelease "$@"
apk=monitor/build/outputs/apk/release/monitor-release.apk
apksigner verify "$apk"
zipalign -c -P 16 4 "$apk"
cp "$apk" dist/colab-monitor.apk
sha256sum dist/colab-monitor.apk
