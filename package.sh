#!/bin/bash
set -euo pipefail
source_zip="$PWD/dist/colab-android-src.zip"
mkdir -p build
tmp=$(mktemp -d "$PWD/build/sources-XXXXXX")
zip -q -r "$tmp/src.zip" README.md gallery.json design/amber* VALIDATION.md ROADMAP.md SDK.md RELEASE.md *.sh *.py requirements.* .gitignore \
  *.gradle gradle.properties gradlew gradlew.bat gradle scripts lib/build.gradle lib/src \
  demo/build.gradle demo/src monitor/build.gradle monitor/build.sh monitor/src monitor/README.md tests .github -x '*__pycache__*'
mv "$tmp/src.zip" "$source_zip"
rmdir "$tmp"
(cd dist && sha256sum colab.aar colab-*.aar colab-demo.apk colab-monitor.apk colab-android-src.zip > SHA256SUMS)
