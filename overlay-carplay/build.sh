#!/bin/sh
# Builds and platform-signs the CarPlay 720 overlay (mg4cpoverlay.apk). The SurfaceView id MUST equal SAIC's
# (AllgoCarplay_EH32 on SWI131 R26: id/renderingSurface 0x7f0a006f): check with
#   aapt2 dump resources AllgoCarplay_EH32.apk | grep renderingSurface   before using it on another firmware.
set -eu
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/$(ls "$SDK/platforms" | sort -V | tail -1)/android.jar"
rm -rf build; mkdir -p build
"$BT/aapt2" compile --dir res -o build/
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --stable-ids stable-ids.txt -o build/unsigned.apk build/*.flat
"$BT/aapt2" dump resources build/unsigned.apk | grep -E "0x7f0a006f id/renderingSurface" >/dev/null || { echo "SurfaceView id wrong" >&2; exit 1; }
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --key ../keys/platform.pk8 --cert ../keys/platform.x509.pem --out ../mg4cpoverlay.apk build/aligned.apk
echo "signed: mg4cpoverlay.apk"
