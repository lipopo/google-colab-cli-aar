#!/bin/bash
set -euo pipefail
mkdir -p tools
checkout() {
 if [[ ! -d $1/.git ]]; then
    git init -q "$1"
    git -C "$1" fetch --depth 1 "$2" "$3"
    git -C "$1" checkout -q --detach FETCH_HEAD
 fi
 test "$(git -C "$1" rev-parse HEAD)" = "$3"
}
checkout upstream https://github.com/googlecolab/google-colab-cli 8ba63ff1702dc15a7ac47bf68d187ca826f1d9b7
checkout tools/kernel https://github.com/googlecolab/jupyter-kernel-client f18e982c3265df5e923aa9def101ab3fd737e139
(
 cd tools
 fetch(){ [[ -f "$1" ]] || curl -fLsS --retry 3 "$2" -o "$1"; }
 fetch jdk.tar.gz https://corretto.aws/downloads/latest/amazon-corretto-21-x64-linux-jdk.tar.gz
 fetch bt.zip https://dl.google.com/android/repository/build-tools_r35_linux.zip
 fetch platform.zip https://dl.google.com/android/repository/platform-35_r02.zip
 fetch apktool.jar https://github.com/iBotPeaches/Apktool/releases/download/v2.12.1/apktool_2.12.1.jar
 fetch py.tgz https://repo.maven.apache.org/maven2/com/chaquo/python/python/3.13.8/python-3.13.8-aarch64-linux-android.tar.gz
 fetch packages.gz https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages.gz
 mkdir -p py jdk
 tar xf py.tgz -C py
 tar xf jdk.tar.gz -C jdk --strip-components=1
 unzip -oq bt.zip
 unzip -oq platform.zip
)
[[ -d tools/compiler ]] || pip install --target tools/compiler ziglang==0.14.1
[[ -d tools/site ]] || bash deps.sh
python3 sshdeps.py
