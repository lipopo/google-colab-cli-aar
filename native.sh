#!/bin/bash
set -euo pipefail
abi=$1
case "$abi" in
  arm64-v8a)   arch=aarch64; linker=linker64 ;;
  armeabi-v7a) arch=arm; linker=linker ;;
  x86_64)      arch=x86_64; linker=linker64 ;;
  x86)         arch=x86; linker=linker ;;
  *) echo "Unsupported ABI: $abi" >&2; exit 1 ;;
esac
lib=tools/forge/$abi/python-3.12.13/lib
dest=lib/build/runtime/$abi/jniLibs/$abi
mkdir -p "$dest"
cp "$lib"/lib{python3.12,crypto_python,ssl_python,sqlite3_python}.so "$dest/"
export ZIG_GLOBAL_CACHE_DIR=$PWD/build/zig
obj=lib/build/runtime/$abi/start.o
target="$arch-linux-android"
if [[ $arch == arm ]]; then target=arm-linux-gnueabi; fi
tools/compiler/ziglang/zig cc -target "$target" -c lib/src/main/cpp/start.S -o "$obj"
extra=()
if [[ $abi == x86 ]]; then
  # The i686 cryptography wheel imports compiler-rt's generic atomic helpers.
  atomic=lib/build/runtime/x86/atomic.o
  tools/compiler/ziglang/zig cc -target x86-linux-android -march=i686 -ffreestanding -fPIC -O2 -c tools/atomic.c -o "$atomic"
  tools/android-15/lld -flavor gnu -shared -z global -z max-page-size=16384 \
    -soname libcolab_atomic.so "$atomic" -o "$dest/libcolab_atomic.so"
  extra+=(-L"$dest" --no-as-needed -lcolab_atomic)
fi
tools/android-15/lld -flavor gnu -pie -z max-page-size=16384 --dynamic-linker="/system/bin/$linker" "$obj" -L"$lib" -lpython3.12 "${extra[@]}" -o "$dest/libcolab.so"
