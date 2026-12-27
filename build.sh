#!/bin/bash
# Jarvis 2 (viewers edition) v2.4 — manual build, no Gradle/Android Studio needed.
# Needs: JDK 17+ (javac, keytool) and Android SDK build-tools 34 + platform android-34.
# Set JAVA_HOME and ANDROID_HOME, or edit the defaults below.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/jdk}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-$HOME/workspace/tools/android-sdk}"
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-34/android.jar"
CP="libs/core-1.13.1-classes.jar:libs/webkit-1.11.0-classes.jar:libs/annotation-1.8.2.jar"
WORK="work"
rm -rf "$WORK"; mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/gen"

echo "== 1. aapt2 =="
"$BT/aapt2" compile --dir res -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/app-unsigned.apk" -I "$AJAR" \
  --manifest AndroidManifest.xml --java "$WORK/gen" -A assets "$WORK/res.zip" \
  --min-sdk-version 26 --target-sdk-version 34 --version-code 7 --version-name "2.4"

echo "== 2. javac =="
find src "$WORK/gen" -name "*.java" > "$WORK/sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 --release 8 -classpath "$AJAR:$CP" \
  -d "$WORK/classes" @"$WORK/sources.txt"

echo "== 3. d8 =="
(cd "$WORK/classes" && "$JAVA_HOME/bin/jar" cf "../classes-all.jar" .)
"$BT/d8" --min-api 26 --lib "$AJAR" --output "$WORK/dex" "$WORK/classes-all.jar" \
  libs/core-1.13.1-classes.jar libs/webkit-1.11.0-classes.jar libs/annotation-1.8.2.jar

echo "== 4. package + sign =="
cp "$WORK/app-unsigned.apk" "$WORK/app.apk"
(cd "$WORK/dex" && "$JAVA_HOME/bin/jar" uf "../app.apk" classes.dex)
"$BT/zipalign" -f 4 "$WORK/app.apk" "$WORK/aligned.apk"
if [ ! -f debug.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore debug.keystore -storepass android \
    -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi
"$BT/apksigner" sign --ks debug.keystore --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android \
  --out Jarvis-2.apk "$WORK/aligned.apk"
"$BT/apksigner" verify --print-certs Jarvis-2.apk | head -3
ls -la Jarvis-2.apk
echo "BUILD OK"
