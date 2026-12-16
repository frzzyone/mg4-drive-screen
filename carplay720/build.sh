#!/bin/sh
# Builds the 1920x720 CarPlay app (patch.py) from the car's own copy and puts it in the car's Download folder.
# Installs nothing: install with the Downloads list (tap carplay720.apk) or `adb install -r`, after the user's OK.
#   sh carplay720/build.sh 192.168.1.73:5556     pull from the car, patch, sign, push
#   sh carplay720/build.sh path/to/Allgo.apk     patch a local copy only
#   add 60 as a second argument for 1920x720 @ 60 fps (build/carplay720-60.apk; default 30, build/carplay720.apk)
# Undo on the car: adb shell pm uninstall com.allgo.carplay.service   (SAIC's original comes back)
set -eu
FPS="${2:-30}"
OUT=build/carplay720$([ "$FPS" = 60 ] && echo -60).apk
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH" ANDROID_HOME="$SDK"
EXPECTED=c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8
mkdir -p build

if [ -f "$1" ]; then
  SRC="$1"; DEV=""
else
  DEV="$1"; SRC=build/AllgoCarplay_EH32-car.apk
  # The system copy, even when a patched update is already installed over it.
  adb -s "$DEV" pull /system/app/AllgoCarplay_EH32/AllgoCarplay_EH32.apk "$SRC"
fi
"$BT/aapt2" dump badging "$SRC" | head -1

python3 carplay720/patch.py "$SRC" build/cp720-unsigned.apk "$FPS"
"$BT/zipalign" -f -p 4 build/cp720-unsigned.apk build/cp720-aligned.apk
"$BT/apksigner" sign --key keys/platform.pk8 --cert keys/platform.x509.pem --out "$OUT" build/cp720-aligned.apk
"$BT/apksigner" verify --print-certs "$OUT" | grep -q "$EXPECTED" || { echo "cert mismatch" >&2; exit 1; }
echo "built: $OUT"

if [ -n "$DEV" ]; then
  adb -s "$DEV" push "$OUT" "/sdcard/Download/$(basename "$OUT")"
  echo "local $(md5 -q "$OUT")"
  echo "car   $(adb -s "$DEV" shell md5sum "/sdcard/Download/$(basename "$OUT")" | cut -d' ' -f1)"
fi
