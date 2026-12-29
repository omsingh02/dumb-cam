#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
BT="$SDK/build-tools/36.0.0"
JAR="$SDK/platforms/android-35/android.jar"
KS="${ANDROID_USER_HOME:-$HOME/.local/share/android}/debug.keystore"
OUT="$ROOT/build"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/cls" "$OUT/dex"

"$BT/aapt2" compile --dir "$ROOT/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$JAR" \
    --manifest "$ROOT/AndroidManifest.xml" --java "$OUT/gen" \
    --min-sdk-version 30 --target-sdk-version 35 "$OUT/res.zip"

javac --release 8 -Xlint:all,-options -Werror -classpath "$JAR" -d "$OUT/cls" \
    "$ROOT/src/com/omsingh/dumbcam/MainActivity.java" \
    "$OUT/gen/com/omsingh/dumbcam/R.java"

"$BT/d8" --min-api 30 --lib "$JAR" --output "$OUT/dex" $(find "$OUT/cls" -name '*.class')

cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias androiddebugkey \
    --ks-pass pass:android --key-pass pass:android \
    --out "$OUT/dumb-cam.apk" "$OUT/aligned.apk"

ls -lh "$OUT/dumb-cam.apk"
