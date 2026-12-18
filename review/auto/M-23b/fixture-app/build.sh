#!/usr/bin/env bash
# Reproducible build of the M-23b synthetic editor fixture (not part of the app source set).
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:?Set ANDROID_HOME}"
BT="$SDK/build-tools/35.0.1"
: "${JAVA_HOME:?Set JAVA_HOME}"
PLATFORM="$SDK/platforms/android-35/android.jar"

rm -rf build
mkdir -p build/classes build/dex
"$JAVA_HOME/bin/javac" -source 8 -target 8 -classpath "$PLATFORM" \
    -d build/classes $(find src -name '*.java')
"$BT/d8" --lib "$PLATFORM" --output build/dex build/classes/org/fcitx/v058fixture/*.class
"$BT/aapt2" link -o build/unaligned.apk -I "$PLATFORM" \
    --manifest AndroidManifest.xml --min-sdk-version 23 --target-sdk-version 35
(cd build/dex && "$JAVA_HOME/bin/jar" uf ../unaligned.apk classes.dex)
"$BT/zipalign" -f 4 build/unaligned.apk build/aligned.apk
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android \
    --key-pass pass:android --out build/m23-fixture.apk build/aligned.apk
"$BT/apksigner" verify build/m23-fixture.apk
ls -l build/m23-fixture.apk
sha256sum build/m23-fixture.apk
