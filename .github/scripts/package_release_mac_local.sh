#!/bin/bash
# Local fallback for release.yml's macOS arm64 job. No keychain or upload.
set -euo pipefail

fail() { echo "$*" >&2; exit 1; }
[[ $# == 3 ]] || fail "Usage: bash $0 <x.y.z> <full-git-commit> <output-directory>"
VERSION=$1
COMMIT=$2
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "Invalid version"
[[ "$COMMIT" =~ ^[0-9a-f]{40}$ ]] || fail "Expected a full commit SHA"
[[ "$(uname -s)-$(uname -m)" == Darwin-arm64 ]] || fail "Requires native macOS arm64"
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
[[ "$(git -C "$ROOT" rev-parse --verify "$COMMIT^{commit}")" == "$COMMIT" ]] || fail "Unknown commit"
mkdir -p "$3"
OUT=$(cd "$3" && pwd)
ZIP="JLShell-$VERSION-mac.zip"
UPDATE="jlshell-app-$VERSION.jar"
for asset in "$ZIP" "$UPDATE" mac-platform.json mac-source.txt SHA256SUMS; do
    [[ ! -e "$OUT/$asset" && ! -L "$OUT/$asset" ]] || fail "Output already exists: $OUT/$asset"
done

JDK=""
for candidate in "${JAVA_HOME:-}" /opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home "$(/usr/libexec/java_home -v 25 2>/dev/null || true)"; do
    if [[ -x "$candidate/bin/jpackage" ]] && grep -Eq '^JAVA_VERSION="25(\.|")' "$candidate/release" && grep -Eq '^OS_ARCH="(aarch64|arm64)"' "$candidate/release"; then
        JDK=$candidate
        break
    fi
done
[[ -n "$JDK" ]] || fail "Set JAVA_HOME to an arm64 JDK 25"
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH"
WORK=$(mktemp -d "${TMPDIR:-/tmp}/jlshell-mac.XXXXXXXX")
trap 'rm -rf -- "$WORK"' EXIT
git -C "$ROOT" archive --format=tar "$COMMIT" | tar -xf - -C "$WORK"
cd "$WORK"
MODULES=$(sed -n 's/^  MODULES: "\([^"]*\)"$/\1/p' .github/workflows/release.yml)
[[ -n "$MODULES" ]] || fail "Missing release runtime modules"
echo "Packaging JLShell $VERSION ($COMMIT) using $JAVA_HOME"
mvn -B -ntp versions:set -DnewVersion="$VERSION" -q
mvn -B -ntp package -DskipTests -pl launcher,app -am -q

SOURCE="app/target/jlshell-app-$VERSION.jar"
LAUNCHER_JAR="launcher/target/jlshell-launcher-$VERSION.jar"
JAR=dist/jlshell-app-native.jar
mkdir -p dist
python3 .github/scripts/slim_distribution.py "$SOURCE" "dist/$UPDATE"
python3 .github/scripts/slim_distribution.py "$SOURCE" "$JAR" --target mac-arm64
echo '{"arch":"arm64"}' > dist/mac-platform.json

# jlink a custom JRE
"$JAVA_HOME/bin/jlink" \
  --module-path "$JAVA_HOME/jmods" \
  --add-modules "$MODULES" \
  --output dist/jre \
  --strip-debug --no-man-pages --no-header-files --vm=server --compress zip-9 --include-locales=en,zh

"dist/jre/bin/java" -Djava.awt.headless=true -cp "$JAR" com.jlshell.app.DistributionSmoke

# Build AppIcon.icns (needed by jpackage)
ICON_PNG=app/src/main/resources/icons/app_icon.png
ICONSET=dist/AppIcon.iconset
mkdir -p "$ICONSET"
for size in 16 32 128 256 512; do
  sips -z $size $size "$ICON_PNG" --out "$ICONSET/icon_${size}x${size}.png" &>/dev/null
  sips -z $((size*2)) $((size*2)) "$ICON_PNG" --out "$ICONSET/icon_${size}x${size}@2x.png" &>/dev/null
done
iconutil -c icns "$ICONSET" -o dist/AppIcon.icns

# Use jpackage to create a proper .app bundle with a native launcher.
# The native launcher sets the process name to "JLShell", so macOS shows
# "Hide JLShell" / "Quit JLShell" instead of the Java class name.
PKG_VERSION="${VERSION#0.}"
PKG_VERSION="1.${PKG_VERSION}"

mkdir -p dist/input
mkdir -p dist/input/app
cp "$LAUNCHER_JAR" dist/input/jlshell-launcher.jar
cp "$JAR" dist/input/app/jlshell-app-bundled.jar

"$JAVA_HOME/bin/jpackage" \
  --type app-image \
  --name JLShell \
  --app-version "$PKG_VERSION" \
  --input dist/input \
  --main-jar jlshell-launcher.jar \
  --main-class com.jlshell.launcher.BootstrapLauncher \
  --runtime-image dist/jre \
  --icon dist/AppIcon.icns \
  --vendor JLShell \
  --description "JLShell" \
  --java-options "--add-exports=java.desktop/sun.swing=ALL-UNNAMED" \
  --java-options "--add-opens=java.desktop/sun.swing=ALL-UNNAMED" \
  --java-options "--add-opens=java.desktop/javax.swing=ALL-UNNAMED" \
  --java-options "-Xms32m" \
  --java-options "-Xmx512m" \
  --java-options "-XX:+ExplicitGCInvokesConcurrent" \
  --java-options "-XX:+UseG1GC" \
  --java-options "-XX:+UseCompactObjectHeaders" \
  --java-options "--enable-native-access=ALL-UNNAMED" \
  --java-options "-XX:G1PeriodicGCInterval=30000" \
  --java-options "-XX:MinHeapFreeRatio=20" \
  --java-options "-XX:MaxHeapFreeRatio=40" \
  --java-options "--add-opens java.base/java.lang=ALL-UNNAMED" \
  --java-options "--add-opens java.desktop/sun.awt=ALL-UNNAMED" \
  --java-options "-Dapple.laf.useScreenMenuBar=true" \
  --java-options "-Dapple.awt.application.appearance=system" \
  --java-options "-Dapple.awt.application.name=JLShell" \
  --dest dist/mac-work

# Localize the macOS application menu metadata used by AppKit.
# Native application menu wiring and these bundle resources allow
# system-generated app-menu labels to follow macOS language fallback.
/usr/libexec/PlistBuddy -c "Delete :NSRequiresAquaSystemAppearance" \
  dist/mac-work/JLShell.app/Contents/Info.plist >/dev/null 2>&1 || true
/usr/libexec/PlistBuddy -c "Add :NSRequiresAquaSystemAppearance bool false" \
  dist/mac-work/JLShell.app/Contents/Info.plist
mkdir -p dist/mac-work/JLShell.app/Contents/Resources/zh-Hans.lproj
cat > dist/mac-work/JLShell.app/Contents/Resources/zh-Hans.lproj/InfoPlist.strings <<'EOF'
"CFBundleDisplayName" = "JLShell";
"CFBundleName" = "JLShell";
"NSHumanReadableCopyright" = "版权所有";
EOF

APP_BUNDLE="dist/mac-work/JLShell.app"
bash .github/scripts/build_mac_notifications.sh "$APP_BUNDLE" "$JAVA_HOME"
lipo -verify_arch arm64 "$APP_BUNDLE/Contents/MacOS/JLShell"
codesign --force --deep --sign - "$APP_BUNDLE"
codesign --verify --deep --strict --verbose=2 "$APP_BUNDLE"
echo "Ad-hoc signature only. This application is not notarized."
ditto -c -k --keepParent --zlibCompressionLevel 9 "$APP_BUNDLE" "dist/$ZIP"

cd dist
unzip -tq "$ZIP"
printf '%s\n' "$COMMIT" > mac-source.txt
shasum -a 256 "$ZIP" "$UPDATE" mac-platform.json mac-source.txt > SHA256SUMS
cp "$ZIP" "$UPDATE" mac-platform.json mac-source.txt SHA256SUMS "$OUT/"
cd "$OUT"
shasum -a 256 -c SHA256SUMS
cat SHA256SUMS
