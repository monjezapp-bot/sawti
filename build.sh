#!/bin/sh
# Builds the APK without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
# Needs: JDK 17, ANDROID_SDK pointing at a SDK with platforms/android-34 and build-tools/34.0.0,
# and the vosk + jna aars in libs/.
set -e
: "${KEYSTORE_PASS:?set KEYSTORE_PASS to the keystore password}"
SDK="${ANDROID_SDK:?set ANDROID_SDK}"
BT="$SDK/build-tools/34.0.0"
PLAT="$SDK/platforms/android-34/android.jar"
SRC=app/src/main
OUT=build
LIBS=libs
mkdir -p "$LIBS"
[ -f "$LIBS/vosk-android.aar" ] || curl -L -o "$LIBS/vosk-android.aar" https://repo1.maven.org/maven2/com/alphacephei/vosk-android/0.3.47/vosk-android-0.3.47.aar
[ -f "$LIBS/jna.aar" ] || curl -L -o "$LIBS/jna.aar" https://repo1.maven.org/maven2/net/java/dev/jna/jna/5.13.0/jna-5.13.0.aar
rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/stage"
(cd "$LIBS" && rm -rf vosk jna && mkdir vosk jna && cd vosk && unzip -qo ../vosk-android.aar && cd ../jna && unzip -qo ../jna.aar)
"$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLAT" --manifest "$SRC/AndroidManifest.xml" \
  --java "$OUT/gen" --min-sdk-version 24 --target-sdk-version 34 -A "$SRC/assets" \
  --version-code 10 --version-name 1.7 --auto-add-overlay "$OUT/res.zip"
javac -encoding UTF-8 -source 1.8 -target 1.8 -nowarn -bootclasspath "$PLAT" \
  -classpath "$PLAT:$LIBS/vosk/classes.jar:$LIBS/jna/classes.jar:$OUT/gen" -d "$OUT/classes" \
  $(find "$SRC/java" "$OUT/gen" -name '*.java')
"$BT/d8" --min-api 24 --lib "$PLAT" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class') \
  "$LIBS/vosk/classes.jar" "$LIBS/jna/classes.jar"
cp "$OUT/base.apk" "$OUT/app.apk"
for abi in arm64-v8a x86_64 armeabi-v7a; do
  [ -d "$LIBS/vosk/jni/$abi" ] || continue
  mkdir -p "$OUT/stage/lib/$abi"
  cp "$LIBS/vosk/jni/$abi/libvosk.so" "$OUT/stage/lib/$abi/"
  cp "$LIBS/jna/jni/$abi/libjnidispatch.so" "$OUT/stage/lib/$abi/"
done

# on-device LLM engine (llama.cpp), built with the NDK for each ABI.
# The executable is shipped as libsawti-llm-exec.so so Android extracts it into
# nativeLibraryDir, which is one of the few places an app may execute a binary from.
if [ -d libs-llama ]; then
  for abi in arm64-v8a x86_64; do
    [ -d "libs-llama/$abi" ] || continue
    mkdir -p "$OUT/stage/lib/$abi"
    cp libs-llama/$abi/*.so "$OUT/stage/lib/$abi/"
  done
fi
(cd "$OUT/dex" && zip -q "../app.apk" classes.dex)
(cd "$OUT/stage" && zip -qr "../app.apk" lib)
"$BT/zipalign" -f -p 4 "$OUT/app.apk" "$OUT/aligned.apk"
[ -f sawti.jks ] || keytool -genkeypair -keystore sawti.jks -alias sawti -keyalg RSA -keysize 2048 \
  -validity 10000 -storepass "$KEYSTORE_PASS" -keypass "$KEYSTORE_PASS" -dname "CN=Sawti, O=Tarek, C=EG"
"$BT/apksigner" sign --ks sawti.jks --ks-pass env:KEYSTORE_PASS --key-pass env:KEYSTORE_PASS \
  --out "$OUT/sawti.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/sawti.apk"
echo "OK -> $OUT/sawti.apk"
