#!/bin/bash
set -eu
export JAVA_HOME=$PWD/tools/jdk
export PATH="$JAVA_HOME/bin:$PWD/tools/android-15:$PATH"
android=tools/android-35/android.jar
mkdir -p build/{test,testdex}
javac --release 8 -cp "$android:build/aar/classes.jar" -d build/test tests/DeviceTest.java
jar cf build/test.jar -C build/test .
d8 --lib "$android" --min-api 26 --output build/testdex build/test.jar build/aar/classes.jar
dir=/data/local/tmp/colabtest
adb shell mkdir -p "$dir"
if [[ "${REUSE_APK:-0}" != 1 ]]; then
adb push build/aar/jni/arm64-v8a/. "$dir/"
adb exec-in "cat > $dir/demo.apk" < dist/colab-demo.apk
fi
adb push build/testdex/classes.dex "$dir/test-$$.dex"
adb shell "cd $dir; chmod 444 test-$$.dex; CLASSPATH=$dir/test-$$.dex app_process / dev.colab.mobile.DeviceTest"
root=$(cat build/aar/assets/colab.sha256)
adb push tests/check.py tests/download.py "$dir/"
adb shell "cd $dir; export PYTHONHOME=$dir/test/colab-$root; export LD_LIBRARY_PATH=$dir:\$PYTHONHOME/ssh PYTHONPATH=\$PYTHONHOME/packages HOME=$dir/test/colab TMPDIR=$dir/test SSL_CERT_FILE=\$PYTHONHOME/packages/certifi/cacert.pem CRYPTOGRAPHY_OPENSSL_NO_LEGACY=1; ./libcolab.so -BP check.py && ./libcolab.so -BP download.py"
