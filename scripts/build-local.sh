set -e
: "${KEYSTORE_PASS:?set KEYSTORE_PASS to the keystore password}"
SDK=/tmp/b/sdk; BT=$SDK/build-tools/34.0.0; PLAT=$SDK/platforms/android-34/android.jar
JAVABIN=/tmp/b/jdk/bin
SRC=/workspace/sawti/app/src/main
OUT=/tmp/b/out
VOSK=/tmp/b/dl/vosk; JNA=/tmp/b/dl/jna
rm -rf $OUT; mkdir -p $OUT/gen $OUT/classes $OUT/dex $OUT/stage
echo "== aapt2 compile =="
$BT/aapt2 compile --dir $SRC/res -o $OUT/res.zip
echo "== aapt2 link =="
$BT/aapt2 link -o $OUT/base.apk -I $PLAT --manifest $SRC/AndroidManifest.xml --java $OUT/gen \
  --min-sdk-version 24 --target-sdk-version 34 -A /tmp/b/assets --version-code 1 --version-name 1.0 \
  --auto-add-overlay $OUT/res.zip
echo "== javac =="
$JAVABIN/javac -encoding UTF-8 -source 1.8 -target 1.8 -nowarn -bootclasspath $PLAT \
  -classpath "$PLAT:$VOSK/classes.jar:$JNA/classes.jar:$OUT/gen" -d $OUT/classes \
  $(find $SRC/java $OUT/gen -name '*.java')
echo "== d8 =="
$BT/d8 --min-api 24 --lib $PLAT --output $OUT/dex $(find $OUT/classes -name '*.class') $VOSK/classes.jar $JNA/classes.jar
ls -la $OUT/dex
echo "== package =="
cp $OUT/base.apk $OUT/app.apk
mkdir -p $OUT/stage/lib/arm64-v8a $OUT/stage/lib/armeabi-v7a
cp $VOSK/jni/arm64-v8a/libvosk.so $OUT/stage/lib/arm64-v8a/
cp $VOSK/jni/armeabi-v7a/libvosk.so $OUT/stage/lib/armeabi-v7a/
cp $JNA/jni/arm64-v8a/libjnidispatch.so $OUT/stage/lib/arm64-v8a/
cp $JNA/jni/armeabi-v7a/libjnidispatch.so $OUT/stage/lib/armeabi-v7a/
(cd $OUT/dex && zip -q $OUT/app.apk classes.dex)
(cd $OUT/stage && zip -q -r $OUT/app.apk lib)
ls -la $OUT/app.apk
echo "== align/sign =="
$BT/zipalign -f -p 4 $OUT/app.apk $OUT/aligned.apk
if [ ! -f /tmp/b/sawti.jks ]; then
  $JAVABIN/keytool -genkeypair -v -keystore /tmp/b/sawti.jks -alias sawti -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEYSTORE_PASS" -keypass "$KEYSTORE_PASS" -dname "CN=Sawti, O=Tarek, C=EG" >/dev/null 2>&1
fi
$BT/apksigner sign --ks /tmp/b/sawti.jks --ks-pass env:KEYSTORE_PASS --key-pass env:KEYSTORE_PASS --out /tmp/b/sawti.apk $OUT/aligned.apk
$BT/apksigner verify --print-certs /tmp/b/sawti.apk | head -5
ls -la /tmp/b/sawti.apk
