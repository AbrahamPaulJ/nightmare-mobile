#!/bin/bash
# build.sh <out.apk> <abi> <check program> <8-bit program> <licences.txt> <folder of assets>: no Gradle. Unsigned, aligned.
set -euo pipefail
OUT=$1 ABI=$2 BIN=$3 ROWS=$4 LIC=$5 ASSETS=$6; HERE=$(cd "$(dirname "$0")" && pwd); W=$(mktemp -d)
BT=$(ls -d "$ANDROID_HOME"/build-tools/3[5-9]* | sort -V | tail -1); JAR=$(ls -d "$ANDROID_HOME"/platforms/android-3[5-9]/android.jar | sort -V | head -1)
mkdir -p "$W/assets" "$W/lib/$ABI" "$W/classes" "$W/dex"; cp "$LIC" "$W/assets/licences.txt"; cp "$ASSETS"/* "$W/assets/"; cp "$BIN" "$W/lib/$ABI/libgpu_check.so"; cp "$ROWS" "$W/lib/$ABI/libneutral.so"
"$BT/aapt2" compile --dir "$HERE/res" -o "$W/res.zip"
"$BT/aapt2" link -o "$W/a.apk" --manifest "$HERE/AndroidManifest.xml" -I "$JAR" -A "$W/assets" "$W/res.zip"
javac -Xlint:all -source 11 -target 11 -classpath "$JAR" -d "$W/classes" "$HERE"/src/com/abrah/gpucheck/*.java
"$BT/d8" --release --min-api 30 --lib "$JAR" --output "$W/dex" $(find "$W/classes" -name '*.class')
(cd "$W" && cp dex/classes.dex . && zip -q a.apk classes.dex && zip -q -r a.apk lib)
"$BT/zipalign" -f -P 16 4 "$W/a.apk" "$OUT"; "$BT/aapt2" dump badging "$OUT" | grep -E '^package|permission|sdkVersion|targetSdk'; ls -l "$OUT"
