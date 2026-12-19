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
 fetch() {
   if [[ ! -f $1 ]]; then
     curl --http1.1 -fLsS --retry 3 "$2" -o "$1.part"
     mv "$1.part" "$1"
   fi
   if [[ -n ${3:-} ]]; then echo "$3  $1" | sha256sum --check; fi
 }
 fetch jdk.tar.gz https://corretto.aws/downloads/latest/amazon-corretto-21-x64-linux-jdk.tar.gz
 fetch bt.zip https://dl.google.com/android/repository/build-tools_r35_linux.zip
 fetch platform.zip https://dl.google.com/android/repository/platform-35_r02.zip
 fetch pt.zip https://dl.google.com/android/repository/platform-tools-latest-linux.zip
 fetch forge.tgz https://github.com/flet-dev/python-build/releases/download/v3.12/python-android-mobile-forge-3.12.tar.gz 2dd912c2c85110fbb4f72c0a5c5eeb0cb8efa01cd7fff90bf608f88f3b724ffa
 fetch tornado.tgz https://files.pythonhosted.org/packages/64/2b/8ff2b41620cbba0eeb0862fed21dcaa5a2ad36c6dd9bb465f9ff7a147be2/tornado-6.6.1.tar.gz 28e6311402af59c8b02e3fa0f5e7d8eb465b25081381803b127d97e6a4395d5a
 llvm=https://raw.githubusercontent.com/llvm/llvm-project/llvmorg-19.1.7/compiler-rt
 fetch atomic.c "$llvm/lib/builtins/atomic.c" 9fcf5fc6f0cb1da23f004fa9bc3af1cfcb5589f0c8d20e7b6de863591b60eb98
 fetch assembly.h "$llvm/lib/builtins/assembly.h" dc287749a96dfb58345d4ad76697fdea61ea04bace341d6c927ff17122b59064
 fetch llvm-license.txt "$llvm/LICENSE.TXT" 1a8f1058753f1ba890de984e48f0242a3a5c29a6a8f2ed9fd813f36985387e8d
 mkdir -p forge jdk sdk/platforms sdk/build-tools
 [[ -x jdk/bin/java ]] || tar xf jdk.tar.gz -C jdk --strip-components=1
 [[ -f android-15/source.properties ]] || unzip -oq bt.zip
 [[ -f android-35/android.jar ]] || unzip -oq platform.zip
 [[ -x platform-tools/adb ]] || unzip -oq pt.zip
 ln -sfn ../platform-tools sdk/platform-tools
 ln -sfn ../../android-35 sdk/platforms/android-35
 ln -sfn ../../android-15 sdk/build-tools/35.0.0
 tar xf forge.tgz -C forge --strip-components=2 install/android
 tar xf tornado.tgz tornado-6.6.1/tornado tornado-6.6.1/LICENSE
 if [[ -z ${LLVM_OBJCOPY:-} ]] && ! command -v llvm-objcopy >/dev/null && [[ ! -x llvm/usr/bin/llvm-objcopy-19 ]]; then
   apt-get download llvm-19
   dpkg-deb -x llvm-19*.deb llvm
   llvm/usr/bin/llvm-objcopy-19 --version
 fi
)
[[ -f local.properties ]] || echo "sdk.dir=$PWD/tools/sdk" >local.properties
[[ -x tools/compiler/ziglang/zig ]] || pip install --target tools/compiler ziglang==0.14.1
bash deps.sh
python3 scripts/fetch.py
