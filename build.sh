#!/bin/sh
# Builds the APK without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
# Needs: JDK 17, ANDROID_SDK pointing at a SDK with platforms/android-34 and build-tools/34.0.0,
# and the vosk + jna aars in libs/.
set -e
SDK="${ANDROID_SDK:?set ANDROID_SDK}"
BT="$SDK/build-tools/34.0.0"
PLAT="$SDK/platforms/android-34/android.jar"
SRC=app/src/main
OUT=build
LIBS=libs
mkdir -p "$LIBS"
[ -f "$LIBS/vosk-android.aar" ] || curl -L -o "$LIBS/vosk-android.aar" https://repo1.maven.org/maven2/com/alphacephei/vosk-android/0.3.47/vosk-android-0.3.47.aar
[ -f "$LIBS/jna.aar" ] || curl -L -o "$LIBS/jna.aar" https://repo1.maven.org/maven2/net/java/dev/jna/jna/5.13.0/jna-5.13.0.aar
# The Arabic speech model is NOT bundled: the app downloads it once (104 MB) or imports a zip.
# If app/src/main/assets/model-ar exists it is packaged as-is; otherwise the APK is small
# and the app offers download/import on first run.
if [ -d app/src/main/assets/model-ar ]; then
  echo "bundling assets/model-ar into the APK"
else
  echo "building without the Arabic model (app will download or import it)"
fi

rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/stage"
(cd "$LIBS" && rm -rf vosk jna && mkdir vosk jna && cd vosk && unzip -qo ../vosk-android.aar && cd ../jna && unzip -qo ../jna.aar)
"$BT/aapt2" compile --dir "$SRC/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLAT" --manifest "$SRC/AndroidManifest.xml" \
  --java "$OUT/gen" --min-sdk-version 24 --target-sdk-version 34 -A "$SRC/assets" \
  --version-code 7 --version-name 1.8.2 --auto-add-overlay "$OUT/res.zip"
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
# Signing. Never keep a keystore or a password in the repository:
#   SAWTI_KEYSTORE=/path/to/real.jks SAWTI_STOREPASS=... sh build.sh   -> real signing
#   (nothing set)                                                      -> throwaway test key in /tmp
if [ -n "$SAWTI_KEYSTORE" ] && [ -f "$SAWTI_KEYSTORE" ]; then
  KS="$SAWTI_KEYSTORE"
  : "${SAWTI_STOREPASS:?set SAWTI_STOREPASS with the keystore password}"
  KS_ALIAS="${SAWTI_ALIAS:-sawti}"
  echo "signing with $KS"
else
  KS="${TMPDIR:-/tmp}/teko-test-$(id -u).jks"
  KS_ALIAS=sawti
  # keep one stable test key so successive test builds update in place
  if [ -f "$KS" ] && [ -f "$KS.pass" ]; then
    SAWTI_STOREPASS=$(cat "$KS.pass")
  else
    SAWTI_STOREPASS=$(head -c 18 /dev/urandom | base64 | tr -dc 'A-Za-z0-9')
    printf '%s' "$SAWTI_STOREPASS" > "$KS.pass"
    rm -f "$KS"
  fi
  if [ ! -f "$KS" ]; then
    keytool -genkeypair -keystore "$KS" -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 \
      -validity 3650 -storepass "$SAWTI_STOREPASS" -keypass "$SAWTI_STOREPASS" \
      -dname "CN=Teko Test, O=test, C=EG" >/dev/null 2>&1
  fi
  echo "WARNING: test signature only ($KS). Not for delivery."
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$SAWTI_STOREPASS" --key-pass "pass:$SAWTI_STOREPASS" \
  --out "$OUT/sawti.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify "$OUT/sawti.apk"
echo "OK -> $OUT/sawti.apk"
