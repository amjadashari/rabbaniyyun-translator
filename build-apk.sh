#!/bin/zsh
# Builds the signed APK -> dist/RabbaniyyunTranslator-<version>.apk
set -e
cd "$(dirname "$0")"
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export RT_KS_PASS=$(cat keystore/password.txt)
echo "sdk.dir=$ANDROID_HOME" > local.properties
GRADLE=${GRADLE:-$(ls -d ~/.gradle/wrapper/dists/gradle-8.14.3-all/*/gradle-8.14.3)/bin/gradle}
$GRADLE --no-daemon assembleRelease
V=$(grep versionName app/build.gradle | sed "s/.*'\(.*\)'.*/\1/")
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk dist/RabbaniyyunTranslator-$V.apk
echo "APK: dist/RabbaniyyunTranslator-$V.apk"
