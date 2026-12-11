#!/bin/sh
# Signs the release APK with the public AOSP test platform key (what the MG4 head unit trusts).
# Build first: Android Studio > Build > Generate App Bundles or APKs > Build APK(s), release variant.
set -eu
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
AOSP=https://android.googlesource.com/platform/build/+/refs/tags/android-9.0.0_r1/target/product/security
EXPECTED=c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8

mkdir -p keys build
for f in platform.pk8 platform.x509.pem; do
  [ -s "keys/$f" ] || curl -fsSL "$AOSP/$f?format=TEXT" | base64 --decode > "keys/$f"
done

"$BT/zipalign" -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk build/aligned.apk
"$BT/apksigner" sign --key keys/platform.pk8 --cert keys/platform.x509.pem --out mg4drive.apk build/aligned.apk
"$BT/apksigner" verify --print-certs mg4drive.apk | grep -q "$EXPECTED" \
  || { echo "cert digest mismatch, expected $EXPECTED" >&2; exit 1; }
echo "signed: mg4drive.apk  (copy to a USB stick and install with the Files app, or: adb install -r mg4drive.apk)"
