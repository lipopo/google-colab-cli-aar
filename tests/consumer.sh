#!/bin/bash
# Compile the SDK guide snippets and a clean APK consumer against only the distributed AAR.
set -euo pipefail
root="$PWD"
export JAVA_HOME="$root/tools/jdk" GRADLE_USER_HOME="$root/tools/gradle-home"
export PATH="$JAVA_HOME/bin:$PATH"
dir=$(mktemp -d "$root/build/consumer-XXXXXX")
unzip -q dist/colab-android-src.zip -d "$dir"
unzip -p dist/colab.aar classes.jar > "$dir/sdk.jar"
cp dist/colab.aar "$dir/demo/"
cd "$dir"
python3 - <<'PY'
from pathlib import Path
import re
snippets = re.findall(r"```java\n(.*?)```",Path("SDK.md").read_text(),re.S)
assert len(snippets) == 7
Path("Examples.java").write_text("""
import dev.colab.mobile.*;
import java.util.*;
import java.io.File;
abstract class Examples {
    abstract void handleEvent(RuntimeManager.Event e);
    abstract void reportProgress(long done, long total);
    abstract void showStep(Environment.Step step);
    void run(android.content.Context context, Colab.Interaction ui, Map<String,String> variables,
        File localScript, File localResult, File localDirectory,
        String gitToken, String author, String email, String message, String hfToken, String datasetRepo,
        String revisionName, String modelRepo) throws Exception {
"""+"\n".join(snippets)+"\n}\n}\n")
PY
"$JAVA_HOME/bin/javac" --release 8 -cp "$root/tools/android-35/android.jar:sdk.jar" Examples.java
sed -i "s/include ':lib', ':demo'/include ':demo'/" settings.gradle
sed -i "s/implementation project(':lib')/implementation files('colab.aar')/" demo/build.gradle
mkdir tools
ln -s "$root/tools/debug.jks" tools/debug.jks
printf 'sdk.dir=%s/tools/sdk\n' "$root" > local.properties
./gradlew :demo:assembleRelease --offline --no-watch-fs
"$root/tools/android-15/apksigner" verify demo/build/outputs/apk/release/demo-release.apk
echo "Guide examples compiled and isolated AAR consumer APK verified"
