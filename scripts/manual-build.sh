#!/usr/bin/env bash
# Gradle daemon band ho toh manual raasta: aapt2 + kotlinc + d8 + apksigner.
# Asli build GitHub Actions workflow (.github/workflows/build.yml) se hota hai.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/android-tools/jdk-21}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-$HOME/android-sdk}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-37/android.jar"
OKHTTP="$HOME/android-tools/okhttp-4.12.0.jar"
OKIO="$HOME/android-tools/okio-jvm-3.6.0.jar"
KOTLINC="$HOME/workspace/tools/kotlinc/bin/kotlinc"
STORE="${JOYRIDE_LIVE_STORE:-$HOME/workspace/joyride-antigravity/variant-b-signing/joyride-live.jks}"
PASS="${JOYRIDE_LIVE_PASSWORD:-$(cat "$HOME/workspace/joyride-antigravity/variant-b-signing/password.txt")}"
OUT="${1:-$HOME/workspace/joyride-antigravity/apk/Joyride-Live-v1.apk}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

echo "== resources =="
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/res.zip"
sed 's|<manifest |<manifest package="inc.fun.joyride.geminilive" |' \
  app/src/main/AndroidManifest.xml > "$WORK/AndroidManifest.xml"
"$BT/aapt2" link -o "$WORK/base.apk" -I "$ANDROID_JAR" \
  --manifest "$WORK/AndroidManifest.xml" \
  --min-sdk-version 33 --target-sdk-version 37 \
  --version-code 1 --version-name 1.0 \
  --java "$WORK/gen" "$WORK/res.zip"

echo "== kotlin =="
find app/src/main/java -name '*.kt' > "$WORK/sources.txt"
find "$WORK/gen" -name '*.java' >> "$WORK/sources.txt"
"$KOTLINC" @"$WORK/sources.txt" \
  -cp "$ANDROID_JAR:$OKHTTP:$OKIO" \
  -jvm-target 17 -include-runtime -d "$WORK/classes.jar"

echo "== dex =="
mkdir -p "$WORK/dex"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 33 --output "$WORK/dex" \
  "$WORK/classes.jar" "$OKHTTP" "$OKIO"

echo "== pack + sign =="
cp "$WORK/base.apk" "$WORK/unsigned.apk"
(cd "$WORK/dex" && zip -q "$WORK/unsigned.apk" classes.dex)
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
mkdir -p "$(dirname "$OUT")"
"$BT/apksigner" sign --ks "$STORE" --ks-key-alias joyridelive \
  --ks-pass "pass:$PASS" --key-pass "pass:$PASS" \
  --out "$OUT" "$WORK/aligned.apk"
"$BT/apksigner" verify --print-certs "$OUT" | head -5
ls -lh "$OUT"
echo "APK taiyaar: $OUT"
