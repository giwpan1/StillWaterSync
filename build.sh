#!/bin/bash
# Builds StillWaterSync.apk without Gradle.
# Needs: JDK 17+, aapt2, zipalign, apksigner, and these paths:
#   ANDROID_JAR (API 34 android.jar), D8_JAR (d8.jar), KOTLINC (Kotlin 2.0.21 compiler folder)
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_JAR:?}" "${D8_JAR:?}" "${KOTLINC:?}"
m=app/src/main; b=build-manual; L=$KOTLINC/lib
rm -rf $b; mkdir -p $b/{sdk,gen,classes,dex}
unzip -qo app/libs/*.aar classes.jar -d $b/sdk
sed 's|<manifest |<manifest package="gr.still.water" |' $m/AndroidManifest.xml > $b/AndroidManifest.xml
prop() { sed -n "s/^$1=//p" gradle.properties | tr -d '\r'; }
aapt2 compile --dir $m/res -o $b/res.zip
aapt2 link -o $b/base.apk -I "$ANDROID_JAR" --manifest $b/AndroidManifest.xml -A $m/assets \
  --min-sdk-version 29 --target-sdk-version 34 --version-code "$(prop VERSION_CODE)" --version-name "$(prop VERSION_NAME)" --java $b/gen $b/res.zip
javac --release 17 -d $b/classes $(find $b/gen -name R.java)
CP=$ANDROID_JAR:$b/sdk/classes.jar:$b/classes:$L/kotlinx-coroutines-core-jvm.jar:$L/parcelize-runtime.jar
"$KOTLINC/bin/kotlinc" $m/java -cp $CP -jvm-target 17 -d $b/classes
(cd $b/classes && jar cf ../app.jar .)
java -cp "$D8_JAR" com.android.tools.r8.D8 --release --min-api 29 --lib "$ANDROID_JAR" --output $b/dex \
  $b/app.jar $b/sdk/classes.jar $L/kotlin-stdlib.jar $L/kotlinx-coroutines-core-jvm.jar $L/parcelize-runtime.jar
(cd $b/dex && zip -q ../base.apk *.dex)
zipalign -f 4 $b/base.apk $b/aligned.apk
KEY=${KEY:-signing.keystore}
[ -f "$KEY" ] || keytool -genkeypair -keystore "$KEY" -storepass android -keypass android -alias key -keyalg RSA -validity 10000 -dname CN=StillWaterSync
apksigner sign --ks "$KEY" --ks-pass pass:android --out StillWaterSync.apk $b/aligned.apk
apksigner verify StillWaterSync.apk && echo OK
