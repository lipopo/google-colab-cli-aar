#!/bin/bash
set -eu
mkdir -p dist
for pair in universal:colab arm64:colab-arm64-v8a armv7:colab-armeabi-v7a x64:colab-x86_64 x86:colab-x86; do
  cp "lib/build/outputs/aar/lib-${pair%:*}-release.aar" "dist/${pair#*:}.aar"
done
cp demo/build/outputs/apk/release/demo-release.apk dist/colab-demo.apk
python3 tests/artifacts.py
