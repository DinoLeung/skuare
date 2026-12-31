#!/bin/sh
# Writes versionName and versionCode from composeApp/build.gradle.kts into the built iOS app's
# Info.plist. Run by the "Set Version From Gradle" build phase of iosApp.xcodeproj. A pre-release
# suffix is dropped, iOS only takes numbers: 0.2.1-rc1 becomes 0.2.1.
set -eu

gradle="$SRCROOT/../composeApp/build.gradle.kts"
name=$(sed -n 's/.*versionName = "\([0-9.]*\).*/\1/p' "$gradle")
code=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' "$gradle")
if [ -z "$name" ] || [ -z "$code" ]; then
	echo "error: no versionName or versionCode in $gradle"
	exit 1
fi

plist="$TARGET_BUILD_DIR/$INFOPLIST_PATH"
/usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $name" -c "Set :CFBundleVersion $code" "$plist"
