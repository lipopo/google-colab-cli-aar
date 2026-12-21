#!/bin/bash
set -euo pipefail
export JAVA_HOME=${JAVA_HOME:-"$PWD/tools/jdk"}
export GRADLE_USER_HOME=${GRADLE_USER_HOME:-"$PWD/tools/gradle-home"}
export PATH="$JAVA_HOME/bin:$PWD/tools/android-15:$PATH"
if [[ ! -e tools/debug.jks ]]; then
 keytool -genkeypair -keystore tools/debug.jks -storepass android -keypass android \
   -alias debug -keyalg RSA -validity 3650 -dname 'CN=Colab Demo'
fi
./gradlew :lib:assembleRelease :demo:assembleRelease "$@"
bash scripts/collect.sh
apksigner verify dist/colab-demo.apk
zipalign -c -P 16 4 dist/colab-demo.apk
bash monitor/build.sh "$@"
bash package.sh
python3 scripts/gallery.py
