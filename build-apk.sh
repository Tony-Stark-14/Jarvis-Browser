#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk="${ANDROID_HOME:?Set ANDROID_HOME to a configured Android SDK}"
tools="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-36/android.jar"
out="$PWD/build/direct"
mkdir -p "$out"/{generated,classes,dex}
"$tools/aapt2" compile --dir app/src/main/res -o "$out/resources.zip"
sed -e 's/<manifest /<manifest package="dev.jarvis.browser" /' -e 's/\${jarvisLabel}/Jarvis/' app/src/main/AndroidManifest.xml > "$out/AndroidManifest.xml"
"$tools/aapt2" link -I "$platform" -R "$out/resources.zip" \
  --manifest "$out/AndroidManifest.xml" --rename-manifest-package dev.jarvis.browser \
  --min-sdk-version 30 --target-sdk-version 36 --version-code 3 --version-name 0.3 \
  --java "$out/generated" -o "$out/resources.apk"
find app/src/main/java app/src/offline/java "$out/generated" -name '*.java' -print > "$out/java-sources"
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -1.8 -encoding UTF-8 -bootclasspath "$platform:$tools/core-lambda-stubs.jar" -d "$out/classes" @"$out/java-sources"
else
  javac -encoding UTF-8 --release 17 -classpath "$platform" -d "$out/classes" @"$out/java-sources"
fi
(cd "$out/classes" && zip -qr "$out/classes.jar" .)
"$tools/d8" --release --min-api 30 --lib "$platform" --output "$out/dex" "$out/classes.jar"
cp "$out/resources.apk" "$out/unsigned.apk"
zip -q -j "$out/unsigned.apk" "$out/dex/classes.dex"
"$tools/zipalign" -f -p 4 "$out/unsigned.apk" "$out/aligned.apk"
"$tools/apksigner" sign --ks "${JARVIS_KEYSTORE:?Set JARVIS_KEYSTORE to a signing keystore}" \
  --ks-key-alias "${JARVIS_KEY_ALIAS:?Set JARVIS_KEY_ALIAS}" --out "$out/Jarvis-0.3-Preview.apk" "$out/aligned.apk"
"$tools/apksigner" verify --verbose "$out/Jarvis-0.3-Preview.apk"
