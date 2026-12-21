#!/bin/bash
# Linux x86_64 with 32-bit execution enabled. Use Android 11 Bionic,
# not a full emulator. Only the interpreter path of the test copy changes.
set -euo pipefail
abi=${1:-x86_64}
case $abi in
  x86) suffix='' ;;
  x86_64) suffix=64 ;;
  *) echo 'Expected x86 or x86_64' >&2; exit 2 ;;
esac
sys=$PWD/tools/x86_64/runtime
if [[ ! -x $sys/linker$suffix || ! -f $sys/lib$suffix/libz.so ]]; then
 (
  cd tools
  [[ -f system.zip ]] || curl -fLsS --retry 3 https://dl.google.com/android/repository/sys-img/android/x86_64-30_r11.zip -o system.zip
  echo '8d591034a4244a920d7a3ec274bb1734dd6474a3d8c11d0fce902010db3a13aa  system.zip' | sha256sum --check
  unzip -qo system.zip x86_64/system.img
  cd x86_64
  # This exact image stores the ext4 system partition at 3 MiB.
  dd if=system.img of=sys.img bs=1M skip=3 count=2048 status=none
  debugfs -R 'dump /system/apex/com.android.runtime.apex runtime.apex' sys.img
  unzip -oq runtime.apex apex_payload.img
  mkdir -p "runtime/lib$suffix/bionic"
  debugfs -R "dump /bin/linker$suffix runtime/linker$suffix" apex_payload.img
  for name in libc libm libdl libdl_android; do
    f="lib$suffix/bionic/$name.so"
    debugfs -R "dump /$f runtime/$f" apex_payload.img
  done
  debugfs -R "dump /system/lib$suffix/libz.so runtime/lib$suffix/libz.so" sys.img
  chmod +x "runtime/linker$suffix"
 )
fi
mkdir -p build/intel
root=$(mktemp -d "$PWD/build/intel/$abi-XXXXXX")
unzip -qo "dist/colab-$abi.aar" -d "$root"
unzip -qo "$root/assets/colab/common.zip" -d "$root"
unzip -qo "$root/assets/colab/$abi.zip" -d "$root"
ln -sf "$sys/linker$suffix" "$root/linker$suffix"
cp tests/check.py tests/download.py tests/commands.py tests/drive.py "$root/"
cd "$root"
for exe in "jni/$abi/libcolab.so" "jni/$abi/libssh.so";do
 python3 - "$exe" <<'END'
import sys,pathlib
p=pathlib.Path(sys.argv[1])
b=p.read_bytes()
b=b.replace(b'/system/bin/linker64\0',b'./linker64'.ljust(21,b'\0')).replace(b'/system/bin/linker\0',b'./linker'.ljust(19,b'\0'))
assert len(b)==p.stat().st_size
p.write_bytes(b)
END
 chmod +x "$exe"
done
export PYTHONHOME=$root PYTHONPATH=$root/packages HOME=$root TMPDIR=$root CRYPTOGRAPHY_OPENSSL_NO_LEGACY=1
export LD_LIBRARY_PATH="$root/jni/$abi:$root/ssh:$sys/lib$suffix/bionic:$sys/lib$suffix"
"$root/jni/$abi/libcolab.so" -BP -m mobile version
"$root/jni/$abi/libcolab.so" -BP check.py
"$root/jni/$abi/libcolab.so" -BP download.py
"$root/jni/$abi/libcolab.so" -BP commands.py
"$root/jni/$abi/libssh.so" -V
