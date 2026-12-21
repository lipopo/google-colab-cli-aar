#!/bin/bash
# Android 16 smoke test for all ABIs advertised by the connected device.
set -euo pipefail
export JAVA_HOME=$PWD/tools/jdk
export PATH="$JAVA_HOME/bin:$PWD/tools/android-15:$PATH"
android=tools/android-35/android.jar
mkdir -p build/{test,testdex}
unzip -p dist/colab.aar classes.jar > build/colab.jar
javac --release 8 -cp "$android:build/colab.jar" -d build/test tests/DeviceTest.java
jar cf build/test.jar -C build/test .
d8 --lib "$android" --min-api 26 --output build/testdex build/test.jar build/colab.jar
dir=/data/local/tmp/colabtest
adb shell mkdir -p "$dir"
adb exec-in "cat > $dir/demo.apk" < dist/colab-demo.apk
adb push build/testdex/classes.dex "$dir/test-$$.dex"
adb push tests/check.py tests/download.py tests/commands.py tests/drive.py "$dir/"
abis=$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
  [[ ",$abis," == *",$abi,"* ]] || continue
  echo "Testing $abi"
  root=$(unzip -p dist/colab.aar "assets/colab/$abi.sha256")
  adb shell "cd $dir; unzip -oq demo.apk 'lib/$abi/*'; cp lib/$abi/* .; chmod 755 lib*.so;
    chmod 444 test-$$.dex; CLASSPATH=$dir/test-$$.dex app_process / dev.colab.mobile.DeviceTest"
  adb shell "cd $dir; export PYTHONHOME=$dir/test/colab-$root; export LD_LIBRARY_PATH=$dir:\$PYTHONHOME/ssh PYTHONPATH=\$PYTHONHOME/packages HOME=$dir/test/colab TMPDIR=$dir/test SSL_CERT_FILE=\$PYTHONHOME/packages/certifi/cacert.pem CRYPTOGRAPHY_OPENSSL_NO_LEGACY=1; ./libcolab.so -BP check.py && ./libcolab.so -BP download.py && ./libcolab.so -BP commands.py && ./libssh.so -V"
done
