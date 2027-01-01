#!/bin/sh
# Builds build/StickShift.apk.
# Needs: JDK, zig, aapt, dalvik-exchange (dx), zipalign, apksigner, and an android.jar (API 23+).
# Usage: ANDROID_JAR=/path/android.jar KEYSTORE=my.keystore KEY_PASS=secret ./build.sh
set -e
: "${ANDROID_JAR:=/usr/lib/android-sdk/platforms/android-23/android.jar}"
: "${KEYSTORE:?set KEYSTORE to your signing keystore}"
: "${KEY_PASS:?set KEY_PASS to its password}"
: "${ZIG:=zig}"
rm -rf build && mkdir -p build/classes build/gen build/stubs build/apk/lib/arm64-v8a
gcc -Wall -o build/test src/test.c && build/test
$ZIG cc -target aarch64-linux-musl -static -O2 -s -Wall -Wextra -o build/apk/lib/arm64-v8a/libstickshift.so src/stickshift.c
# stubs: Quick Settings classes newer than API 23, compiled against but not packaged
javac -source 8 -target 8 -Xlint:-options -bootclasspath "$ANDROID_JAR" -d build/stubs stubs/android/service/quicksettings/*.java
aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -I "$ANDROID_JAR"
javac -encoding utf-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$ANDROID_JAR" -classpath build/stubs -d build/classes java/app/stickshift/*.java build/gen/app/stickshift/R.java
dalvik-exchange --dex --output=build/apk/classes.dex build/classes
aapt package -f -M AndroidManifest.xml -S res -I "$ANDROID_JAR" --min-sdk-version 28 --target-sdk-version 33 -F build/unaligned.apk
(cd build/apk && zip -q ../unaligned.apk classes.dex lib/arm64-v8a/libstickshift.so)
zipalign -f -p 4 build/unaligned.apk build/aligned.apk
apksigner sign --ks "$KEYSTORE" --ks-pass env:KEY_PASS --out build/StickShift.apk build/aligned.apk
echo "built build/StickShift.apk"
