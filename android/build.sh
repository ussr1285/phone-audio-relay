#!/usr/bin/env bash
# Gradle 없이 SDK build-tools + javac 로 앱을 빌드한다.
#   bash android/build.sh                 -> android/build/phone-audio-relay.apk
#   ADB_INSTALL=1 bash android/build.sh   (연결된 휴대폰에 설치까지)
# 필요: Android SDK(build-tools, platforms), JDK 17 (JAVA_BIN 으로 bin 폴더 지정)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
PLAT="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
JBIN="${JAVA_BIN:-$LOCALAPPDATA/jdk17/bin}"
export JAVA_HOME="$(cd "$JBIN/.." && (pwd -W 2>/dev/null || pwd))"
KS="${KEYSTORE:-$HOME/.android/debug.keystore}"
OUT="$HERE/build"
APK="$OUT/phone-audio-relay.apk"
exe() { [[ -e "$1.exe" ]] && echo "$1.exe" || { [[ -e "$1.bat" ]] && echo "$1.bat" || echo "$1"; }; }
AAPT2="$(exe "$BT/aapt2")"; D8="$(exe "$BT/d8")"; ZIPALIGN="$(exe "$BT/zipalign")"; APKSIGNER="$(exe "$BT/apksigner")"
JAVAC="$(exe "$JBIN/javac")"

rm -rf "$OUT" && mkdir -p "$OUT/gen" "$OUT/obj" "$OUT/dex"
echo "== resources"
"$AAPT2" compile --dir "$HERE/res" -o "$OUT/res.zip"
"$AAPT2" link -o "$OUT/base.apk" -I "$PLAT" --manifest "$HERE/AndroidManifest.xml" \
  --java "$OUT/gen" --auto-add-overlay "$OUT/res.zip"

echo "== java"
find "$HERE/src" "$OUT/gen" -name '*.java' | { command -v cygpath >/dev/null && xargs cygpath -m || cat; } >"$OUT/sources.txt"
"$JAVAC" -encoding UTF-8 -source 8 -target 8 -nowarn -Xlint:-options -classpath "$PLAT" -d "$OUT/obj" @"$OUT/sources.txt"

echo "== dex"
"$D8" --min-api 26 --lib "$PLAT" --output "$OUT/dex" $(find "$OUT/obj" -name '*.class')

echo "== package + sign"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
python -c "import zipfile,sys;z=zipfile.ZipFile(sys.argv[1],'a');z.write(sys.argv[2],'classes.dex');z.close()" \
  "$OUT/unsigned.apk" "$OUT/dex/classes.dex"
"$ZIPALIGN" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$APKSIGNER" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out "$APK" "$OUT/aligned.apk"
"$APKSIGNER" verify "$APK" && echo "built $APK ($(du -h "$APK" | cut -f1))"

if [[ "${ADB_INSTALL:-}" == 1 ]]; then
  adb install -r "$APK"
fi
