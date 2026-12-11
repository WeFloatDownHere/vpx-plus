#!/bin/bash
# Replaces the official app's screens with VPX Plus. Run from the repository root of the build (with engine/ and plus/).
set -e
APP=engine/apps/android/app
SRC=$APP/src/main/java/org/vpinball/app
# official Kotlin app (screens, managers) is not used: only the engine bridge (jni/VPinballJNI.java) and SDL stay
find $SRC -name '*.kt' -delete
rm -rf $SRC/ui $SRC/util $SRC/di
cp -r plus/app/src/main/java/. $APP/src/main/java/
cp plus/app/src/main/AndroidManifest.xml $APP/src/main/AndroidManifest.xml
# VPX Plus icon and launcher artwork (replace the official ones)
cp -r plus/app/src/main/res/. $APP/src/main/res/
# the official flavour manifests add the old launcher activity: replace with empty ones
for f in mobile quest; do
  if [ -f $APP/src/$f/AndroidManifest.xml ]; then
    printf '<?xml version="1.0" encoding="utf-8"?>\n<manifest xmlns:android="http://schemas.android.com/apk/res/android" />\n' > $APP/src/$f/AndroidManifest.xml
  fi
done
mkdir -p $APP/src/plus
cp -r plus/app/src/plus/. $APP/src/plus/
# our own assets live beside the engine's (the engine's asset folder is wiped and refilled on every build)
sed -i 's#sourceSets { named("main") { jniLibs.srcDir("src/main/jniLibs") } }#sourceSets { named("main") { jniLibs.srcDir("src/main/jniLibs"); assets.srcDir("src/plus/assets") } }#' $APP/build.gradle.kts
grep -q 'src/plus/assets' $APP/build.gradle.kts

# Google sign-in (score backup): Credential Manager + Google ID
grep -q 'androidx.credentials:credentials:' $APP/build.gradle.kts || sed -i 's#^dependencies {#dependencies {\n    implementation("androidx.credentials:credentials:1.3.0")\n    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")\n    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")#' $APP/build.gradle.kts
grep -q 'identity.googleid' $APP/build.gradle.kts
# .rar archives (tables are often shared this way)
grep -q 'com.github.junrar:junrar' $APP/build.gradle.kts || sed -i 's#^dependencies {#dependencies {\n    implementation("com.github.junrar:junrar:7.5.5")#' $APP/build.gradle.kts
grep -q 'com.github.junrar:junrar' $APP/build.gradle.kts
# identity
sed -i 's/applicationId = "org.vpinball.vpinball_bgfx"/applicationId = "org.vpinball.plus"/' $APP/build.gradle.kts
sed -i 's#<string name="app_name">Visual Pinball</string>#<string name="app_name">VPX Plus</string>#' $APP/src/main/res/values/strings.xml
# keep everything of ours (activities by manifest; JNI and callbacks by name)
cat >> $APP/proguard-rules.pro <<'PRO'
-keep class org.vpinball.app.** { *; }
-keep interface org.vpinball.app.jni.** { *; }
-dontwarn org.slf4j.**
-dontwarn com.github.junrar.**
PRO
base64 --decode plus/signing/vpxplus.jks.b64 > $APP/vpinball.jks
