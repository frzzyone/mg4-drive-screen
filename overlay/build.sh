#!/bin/sh
# Builds and platform-signs the SystemUI overlay that hides SAIC's fog button and volume bar. The view ids MUST equal
# SystemUI's (A9_Systemui_V1.0.0.140, SWI131: img_front_lamp 0x7f0800ae, img_rear_lamp 0x7f0800b0); check with
#   aapt2 dump resources SystemUI.apk | grep -E "img_(front|rear)_lamp|volume|layout_root"   before using it on another
# firmware (volume: layout_root 0x7f08010c, iv_volume_type 0x7f0800f5, seekbar_volume 0x7f08015c, tv_volume_type
# 0x7f0801ce, tv_volume_value 0x7f0801cf).
set -eu
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/android-35/android.jar"
rm -f build/*.flat build/*.apk; mkdir -p build
"$BT/aapt2" compile --dir res -o build/
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --stable-ids stable-ids.txt -o build/unsigned.apk build/*.flat
"$BT/aapt2" dump resources build/unsigned.apk | grep -E "0x7f0800ae id/img_front_lamp" >/dev/null || { echo "front lamp id wrong" >&2; exit 1; }
"$BT/aapt2" dump resources build/unsigned.apk | grep -E "0x7f0800b0 id/img_rear_lamp" >/dev/null || { echo "rear lamp id wrong" >&2; exit 1; }
for id in "0x7f08010c id/layout_root" "0x7f0800f5 id/iv_volume_type" "0x7f08015c id/seekbar_volume" \
          "0x7f0801ce id/tv_volume_type" "0x7f0801cf id/tv_volume_value"; do
  "$BT/aapt2" dump resources build/unsigned.apk | grep -E "$id" >/dev/null || { echo "volume id wrong: $id" >&2; exit 1; }
done
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --key ../keys/platform.pk8 --cert ../keys/platform.x509.pem --out ../mg4overlay.apk build/aligned.apk
echo "signed: mg4overlay.apk"
