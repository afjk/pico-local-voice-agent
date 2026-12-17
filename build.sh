#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
source tools/common.sh
source tools/deps.sh
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
bt="$sdk/build-tools/35.0.1"
platform="$sdk/platforms/android-35/android.jar"
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/28.1.13356709}"
arch=arm64-v8a
cmake -S native -B "$w/native" -G Ninja -DW="$w" \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$arch" -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release
cmake --build "$w/native" -j "${JOBS:-6}" --target pico_voice

out=$(mktemp -d "$w/pack.XXXXXX")
mkdir -p "$out/aar/jni/$arch" "$out/classes" "$out/aar/assets/localvoice" "$w/dist"
cp core/AndroidManifest.xml "$out/aar/"
printf '%s\n' '-keep class jp.localvoice.core.** { *; }' > "$out/aar/proguard.txt"
touch "$out/aar/R.txt"
javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$platform" -d "$out/classes" core/*.java
jar cf "$out/aar/classes.jar" -C "$out/classes" .
"$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-strip" --strip-unneeded -o "$out/aar/jni/$arch/libpico_voice.so" "$w/native/libpico_voice.so"
cp "$w/ort/jni/$arch/libonnxruntime.so" "$out/aar/jni/$arch/"
cp licenses/*.txt "$out/aar/assets/localvoice/"
cp "$w/cache/ThirdPartyNotices.txt" "$out/aar/assets/localvoice/ORT-ThirdPartyNotices.txt"
cp "$ndk/NOTICE" "$out/aar/assets/localvoice/NDK-NOTICE.txt"
(cd "$out/aar"; zip -qr "$out/VoiceAgentPDD.aar" .)
cp "$out/VoiceAgentPDD.aar" "$w/dist/"
unzip -q "$w/dist/VoiceAgentPDD.aar" -d "$out/check"
lib="$out/check/classes.jar"

# This local test identity is shared by the two demo builds. Never publish it.
key="$w/demo.jks"
secret="$w/demo.pass"
if [[ ! -f "$key" ]]; then
    (umask 077
     openssl rand -hex 24 > "$secret"
     keytool -genkeypair -keystore "$key" -alias demo -storepass:file "$secret" -keypass:file "$secret" \
         -keyalg RSA -validity 3650 -dname "CN=Local Voice Demo")
fi
for steps in 2 4; do
    part="$out/pdd$steps"
    mkdir -p "$part/apk/lib" "$part/classes"
    for name in Demo.java TimingView.java ModelFiles.java AndroidManifest.xml; do
        sed -e "s/jp[.]localvoice[.]demo/jp.localvoice.demo.pdd$steps/g" \
            -e "s/• PDD/• PDD$steps/" "demo/$name" > "$part/$name"
    done
    javac --release 8 -Xlint:-options -encoding UTF-8 -cp "$platform:$lib" -d "$part/classes" "$part"/*.java
    "$bt/d8" --lib "$platform" --min-api 28 --output "$part/apk" "$part"/classes/jp/localvoice/demo/pdd"$steps"/*.class "$lib"
    cp -R "$out/check/jni/$arch" "$part/apk/lib/"
    cp -R "$out/check/assets" "$part/apk/"
    "$bt/aapt2" link -I "$platform" --manifest "$part/AndroidManifest.xml" -o "$part/demo.apk"
    (cd "$part/apk"; zip -q -r "$part/demo.apk" .)
    "$bt/zipalign" -f -P 16 4 "$part/demo.apk" "$part/aligned.apk"
    apk="$w/dist/VoiceDemoPDD$steps.apk"
    "$bt/apksigner" sign --ks "$key" --ks-pass "file:$secret" \
        --v4-signing-enabled false --out "$apk" "$part/aligned.apk"
    "$bt/apksigner" verify "$apk"
    "$bt/aapt2" dump permissions "$apk"
done
(cd "$w/dist" && shasum -a 256 VoiceAgentPDD.aar VoiceDemoPDD{2,4}.apk)
