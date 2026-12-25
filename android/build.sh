#!/bin/bash
set -e
cd "$(dirname "$0")"
# Signing key guard: debug.keystore is gitignored and never in the
# repo, so a fresh clone does not have it. NEVER auto-create one:
# a new keystore means a different signer, and Android will refuse
# to install the APK as an update over the app on the phone (the
# app would have to be uninstalled, losing all Safe keys). Fail
# fast, before building anything, until the real key is restored
# from the backup outside the repo.
if [ ! -f debug.keystore ]; then
  echo "ERROR: android/debug.keystore missing - refusing to build." >&2
  echo "Do NOT generate a new keystore: a different signer cannot update the installed app." >&2
  echo "Restore the original from the backup outside the repo:" >&2
  echo "  cp ~/workspace/Instaweather-keystore-backup/debug.keystore android/debug.keystore" >&2
  exit 1
fi
export JAVA_HOME="$HOME/workspace/tools/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$HOME/workspace/tools/android-sdk"
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-34/android.jar"
rm -rf build && mkdir -p build/compiled build/gen build/classes build/dex
"$BT/aapt2" compile --dir res -o build/compiled/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$AJAR" --manifest AndroidManifest.xml --java build/gen --min-sdk-version 26 --target-sdk-version 34 --version-code 181 --version-name 4.61 build/compiled/res.zip
find src build/gen -name "*.java" > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$AJAR" -d build/classes @build/sources.txt
"$BT/d8" --lib "$AJAR" --min-api 26 --output build/dex $(find build/classes -name "*.class")
cd build/dex && zip -q ../unsigned.apk classes.dex && cd ../..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android --out "$HOME/workspace/your_files/instaweather.apk" build/aligned.apk
echo BUILD_OK
