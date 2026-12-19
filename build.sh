#!/bin/bash
set -euo pipefail
export JAVA_HOME=$PWD/tools/jdk
export PATH="$JAVA_HOME/bin:$PWD/tools/android-15:$PATH"
android=tools/android-35/android.jar
mkdir -p build/{library,demo,dex} dist
bash native.sh
python3 pack.py
cp lib/AndroidManifest.xml build/aar/
touch build/aar/R.txt
javac --release 8 -classpath "$android" -d build/library lib/*.java
jar cf build/aar/classes.jar -C build/library .
(cd build/aar && zip -q -0 -r ../../dist/colab.aar .)
tmp=$(mktemp -d "$PWD/build/apk-XXXXXX")
unzip -q dist/colab.aar -d "$tmp"
javac --release 8 -classpath "$android:$tmp/classes.jar" -d build/demo demo/*.java
jar cf build/demo.jar -C build/demo .
d8 --lib "$android" --min-api 26 --output build/dex "$tmp/classes.jar" build/demo.jar
aapt2 link -I "$android" --manifest demo/AndroidManifest.xml -o "$tmp/base.apk"
java -jar tools/apktool.jar d -s -p build/framework -o "$tmp/app" "$tmp/base.apk"
cp build/dex/classes*.dex "$tmp/app/"
mv "$tmp/jni" "$tmp/app/lib"
mv "$tmp/assets" "$tmp/app/"
java -jar tools/apktool.jar b -p build/framework "$tmp/app" -o "$tmp/unsigned.apk"
zipalign -P 16 -f 4 "$tmp/unsigned.apk" "$tmp/aligned.apk"
if [[ ! -e tools/debug.jks ]]; then
 keytool -genkeypair -keystore tools/debug.jks -storepass android -keypass android -alias debug -keyalg RSA -validity 3650 -dname 'CN=Colab Demo'
fi
apksigner sign --v4-signing-enabled false --ks tools/debug.jks --ks-pass pass:android --out dist/colab-demo.apk "$tmp/aligned.apk"
apksigner verify dist/colab-demo.apk
ls -lh dist
