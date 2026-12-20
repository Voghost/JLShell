#!/bin/bash
# Compile for the launcher architecture before signing the complete app bundle.
set -euo pipefail
bundle="${1:?missing .app path}"
jdk="${2:?missing JDK path}"
root="$(cd "$(dirname "$0")/../.." && pwd)"
exe="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleExecutable' "$bundle/Contents/Info.plist")"
archs=()
for arch in $(lipo -archs "$bundle/Contents/MacOS/$exe"); do
    archs+=(-arch "$arch")
done
mkdir -p "$bundle/Contents/Frameworks"
xcrun clang -dynamiclib -fobjc-arc -fblocks -Os -mmacosx-version-min=11.0 "${archs[@]}" \
    -I"$jdk/include" -I"$jdk/include/darwin" -framework Foundation -framework UserNotifications \
    -install_name '@rpath/libjlshellnotifications.dylib' "$root/app/src/main/native/macos/Notifications.m" \
    -o "$bundle/Contents/Frameworks/libjlshellnotifications.dylib"
