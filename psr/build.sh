#!/usr/bin/env bash
# Build PSR from the official Screen Remote 4.4.3.22 arm64-v8a release APK.
#
#   psr/build.sh <Screen.Remote-arm64-v8a-4.4.3.22.apk> [output.apk]
#
# Needs: bash, curl, unzip, python3, Java 17+ (javac/keytool), Maven (mvn).
# Tools (apktool, Android build-tools, android.jar) are downloaded once into
# $PSR_WORK/tools (default: .psr-build/ at the repository root, git-ignored).
#
# Signing: set PSR_KEYSTORE, PSR_KEY_ALIAS, PSR_KS_PASS to use your own key.
# Otherwise a key is generated once in $PSR_WORK/psr-release.jks. Keep that
# file: every later PSR update must be signed with the same key.
set -euo pipefail

IN=${1:?usage: psr/build.sh <Screen.Remote-arm64-v8a-4.4.3.22.apk> [output.apk]}
PSR_DIR=$(cd "$(dirname "$0")" && pwd)
REPO_DIR=$(dirname "$PSR_DIR")
WORK=${PSR_WORK:-$REPO_DIR/.psr-build}
TOOLS=$WORK/tools
OUT=${2:-$WORK/PSR-arm64-v8a-4.4.3.22.apk}

EXPECTED_SHA256=a3c9a64cb19073f97478d64de9c15e7aa8e24726494b33a749634b730b0ec5eb
BUILD_TOOLS_ZIP=build-tools_r36.1_linux.zip
PLATFORM_ZIP=platform-35_r02.zip
APKTOOL_VERSION=3.0.3

mkdir -p "$TOOLS"
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS 2>/dev/null || true

# ------------------------------------------------------------------ tools
if [ ! -x "$TOOLS/build-tools/zipalign" ]; then
  echo "> downloading Android build-tools"
  curl -fsSL -o "$TOOLS/bt.zip" "https://dl.google.com/android/repository/$BUILD_TOOLS_ZIP"
  rm -rf "$TOOLS/bt" && unzip -q "$TOOLS/bt.zip" -d "$TOOLS/bt"
  mv "$TOOLS"/bt/* "$TOOLS/build-tools" && rm -rf "$TOOLS/bt" "$TOOLS/bt.zip"
fi
if [ ! -f "$TOOLS/android.jar" ]; then
  echo "> downloading android.jar"
  curl -fsSL -o "$TOOLS/platform.zip" "https://dl.google.com/android/repository/$PLATFORM_ZIP"
  unzip -q -j -o "$TOOLS/platform.zip" '*/android.jar' -d "$TOOLS" && rm -f "$TOOLS/platform.zip"
fi
if [ ! -d "$TOOLS/apktool/lib" ]; then
  echo "> fetching apktool $APKTOOL_VERSION"
  mkdir -p "$TOOLS/apktool"
  cat > "$TOOLS/apktool/pom.xml" <<EOF
<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>
<groupId>psr</groupId><artifactId>apktool-deps</artifactId><version>1</version>
<repositories>
  <repository><id>google</id><url>https://maven.google.com</url></repository>
  <repository><id>jitpack</id><url>https://jitpack.io</url></repository>
</repositories>
<dependencies><dependency><groupId>org.apktool</groupId><artifactId>apktool-cli</artifactId><version>$APKTOOL_VERSION</version></dependency></dependencies>
</project>
EOF
  (cd "$TOOLS/apktool" && mvn -q dependency:copy-dependencies -DoutputDirectory=lib)
fi
apktool() { java -cp "$TOOLS/apktool/lib/*" brut.apktool.Main "$@"; }
baksmali() { java -cp "$TOOLS/apktool/lib/*" com.android.tools.smali.baksmali.Main "$@"; }
BT=$TOOLS/build-tools

# ------------------------------------------------------------------ input
SHA=$(sha256sum "$IN" | cut -d' ' -f1)
if [ "$SHA" != "$EXPECTED_SHA256" ]; then
  echo "! input sha256 $SHA differs from the 4.4.3.22 arm64-v8a release this patch set was made for" >&2
  echo "! continuing; patch.py stops if the code it edits does not match" >&2
fi

# ------------------------------------------------------------------ decode + patch
DEC=$WORK/decoded
rm -rf "$DEC"
echo "> decoding"
apktool d -q -f "$IN" -o "$DEC"
echo "> patching"
python3 -I "$PSR_DIR/patch.py" "$DEC" "$PSR_DIR"

# ------------------------------------------------------------------ injected code
echo "> compiling injected code"
CLS=$WORK/classes
DEX=$WORK/dex
rm -rf "$CLS" "$DEX" && mkdir -p "$CLS" "$DEX"
javac -source 8 -target 8 -Xlint:-options -nowarn -encoding UTF-8 \
  -bootclasspath "$TOOLS/android.jar" -d "$CLS" \
  $(find "$PSR_DIR/inject/java" -name '*.java')
"$BT/d8" --release --min-api 23 --lib "$TOOLS/android.jar" --output "$DEX" \
  $(find "$CLS" -name '*.class')
baksmali d "$DEX/classes.dex" -o "$DEC/smali_classes2"
cp -r "$PSR_DIR/inject/smali/." "$DEC/smali_classes2/"

# ------------------------------------------------------------------ build + sign
echo "> building"
apktool b -q "$DEC" -o "$WORK/unsigned.apk"
"$BT/zipalign" -f -P 16 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"

if [ -z "${PSR_KEYSTORE:-}" ]; then
  PSR_KEYSTORE=$WORK/psr-release.jks
  PSR_KEY_ALIAS=psr
  if [ ! -f "$PSR_KEYSTORE" ]; then
    echo "> generating signing key $PSR_KEYSTORE"
    PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
    keytool -genkeypair -keystore "$PSR_KEYSTORE" -alias "$PSR_KEY_ALIAS" -keyalg RSA -keysize 4096 \
      -validity 36500 -dname "CN=PSR" -storepass "$PASS" -keypass "$PASS" >/dev/null
    printf '%s\n' "$PASS" > "$PSR_KEYSTORE.pass"
    chmod 600 "$PSR_KEYSTORE" "$PSR_KEYSTORE.pass"
  fi
  PSR_KS_PASS=$(cat "$PSR_KEYSTORE.pass")
fi
"$BT/apksigner" sign --ks "$PSR_KEYSTORE" --ks-key-alias "${PSR_KEY_ALIAS:-psr}" \
  --ks-pass "pass:$PSR_KS_PASS" --key-pass "pass:$PSR_KS_PASS" \
  --out "$OUT" "$WORK/aligned.apk"
"$BT/apksigner" verify "$OUT" > "$WORK/verify.log" 2>&1 || { cat "$WORK/verify.log"; exit 1; }
rm -f "$OUT.idsig"
echo "> done: $OUT"
