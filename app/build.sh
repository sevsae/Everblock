#!/bin/sh
# Builds Everblock.apk with the Android SDK's own tools.
# Usage: app/build.sh LIBS VERSION_CODE MINECRAFT KEYSTORE OUT.apk   (LIBS holds arm64-v8a/ and/or x86_64/)
set -eu
libs=$(realpath "$1") code=$2 minecraft=$3 key=$(realpath "$4") out=$(realpath -m "$5")
here=$(cd "$(dirname "$0")" && pwd)
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 ! -name '*rc*' | sort -V | tail -1)
platform=$(find "$ANDROID_HOME/platforms" -mindepth 1 -maxdepth 1 -name 'android-3[5-9]' | sort -V | tail -1)/android.jar
work=$(mktemp -d)
cd "$work"

mkdir -p res/drawable res/values gen classes pack/lib
cp "$here/icon.xml" res/drawable/
echo "<resources><string name=\"minecraft\">$minecraft</string></resources>" > res/values/strings.xml
"$tools/aapt2" compile --dir res -o res.zip
"$tools/aapt2" link res.zip -I "$platform" --manifest "$here/AndroidManifest.xml" --java gen -o app.apk \
  --min-sdk-version 30 --target-sdk-version 35 --version-code "$code" --version-name "$minecraft-$code"
find "$here" gen -name '*.java' > sources
javac --release 17 -classpath "$platform" -d classes @sources
(cd classes && jar cf ../classes.jar .)
"$tools/d8" --release --min-api 30 --lib "$platform" --output pack classes.jar
for abi in arm64-v8a x86_64; do
  [ ! -d "$libs/$abi" ] || cp -r "$libs/$abi" pack/lib/
done
mkdir pack/licenses
cp "$libs"/*.txt "$libs"/*.md pack/licenses/
(cd pack && zip -qr ../app.apk .)
"$tools/zipalign" -P 16 -f 4 app.apk aligned.apk
# What keeps the key safe is that only its owner and GitHub's secrets have the file: its password is a plain word.
"$tools/apksigner" sign --ks "$key" --ks-pass pass:everblock --out "$out" aligned.apk
"$tools/apksigner" verify --print-certs "$out"
ls -l "$out"
rm -rf "$work"
