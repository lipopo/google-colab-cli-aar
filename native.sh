#!/bin/bash
set -eu
lib=tools/py/prefix/lib
dest=build/aar/jni/arm64-v8a
mkdir -p "$dest"
cp "$lib"/lib{python3.13,crypto_python,ssl_python,sqlite3_python}.so "$dest/"
export ZIG_GLOBAL_CACHE_DIR=$PWD/build/zig
tools/compiler/ziglang/zig cc -target aarch64-linux-android -c lib/start.S -o build/start.o
tools/android-15/lld -flavor gnu -pie -z max-page-size=16384 --dynamic-linker=/system/bin/linker64 build/start.o -L"$lib" -lpython3.13 -o "$dest/libcolab.so"
