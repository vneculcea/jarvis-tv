#!/bin/bash
# Builds build/jarvis-tv.apk with the plain Android tools: no Gradle, no libraries.
# Needs a JDK 17 (JAVA_HOME) and an Android SDK (ANDROID_HOME) with platforms;android-30 and build-tools;34.0.0.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}
SDK=${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}; BT=$SDK/build-tools/34.0.0; JAR=$SDK/platforms/android-30/android.jar
# Your own key, made on first use and never committed. An update must be signed with the key of the first install.
KEY=${JARVIS_KEY:-$HOME/.jarvis-tv/signing.keystore}; PASS_FILE=${JARVIS_KEY_PASS:-$HOME/.jarvis-tv/password}
if [ ! -f "$KEY" ]; then
  mkdir -p "$(dirname "$KEY")"; chmod 700 "$(dirname "$KEY")"
  (umask 077; openssl rand -hex 24 > "$PASS_FILE")
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEY" -alias home -keyalg RSA -keysize 3072 -validity 10000 \
    -storepass:file "$PASS_FILE" -dname "CN=Jarvis TV" 2>/dev/null
fi
VERSION=$(cat ../VERSION); IFS=. read -r a b c <<<"$VERSION"
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT; mkdir -p "$W/gen" "$W/classes" build
"$BT/aapt2" compile --dir res -o "$W/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml "$W/res.zip" --min-sdk-version 28 --target-sdk-version 28 \
  --rename-manifest-package io.github.vneculcea.jarvistv \
  --version-code $((a * 10000 + b * 100 + c)) --version-name "$VERSION" --java "$W/gen" -o "$W/app.apk"
find src "$W/gen" -name '*.java' -print0 | xargs -0 "$JAVA_HOME/bin/javac" --release 8 -Xlint:-options -encoding UTF-8 -classpath "$JAR" -d "$W/classes"
find "$W/classes" -name '*.class' -print0 | xargs -0 "$BT/d8" --release --min-api 28 --lib "$JAR" --output "$W"
(cd "$W" && zip -q -X app.apk classes.dex)
"$BT/zipalign" -f -p 4 "$W/app.apk" "$W/aligned.apk"
"$BT/apksigner" sign --ks "$KEY" --ks-pass "file:$PASS_FILE" --out build/jarvis-tv.apk "$W/aligned.apk"
"$BT/apksigner" verify build/jarvis-tv.apk
rm -f build/*.idsig
shasum -a 256 build/jarvis-tv.apk
