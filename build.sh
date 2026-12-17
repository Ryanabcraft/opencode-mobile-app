#!/usr/bin/env bash
# Build manual do APK (sem Gradle): aapt2 + javac + d8 + zipalign + apksigner.
set -euo pipefail
cd "$(dirname "$0")"

TC="${TOOLCHAIN:-$HOME/workspace/opencode-for-celular-work/toolchain}"
export JAVA_HOME="${JAVA_HOME:-$TC/jdk-17.0.21.1+2}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_HOME:-$TC/android-sdk}"
BT=$(ls -d "$SDK"/build-tools/*/ | sort -V | tail -1); BT=${BT%/}
JAR=$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)
OUT=build
rm -rf "$OUT" && mkdir -p "$OUT/classes" "$OUT/dex"

# targetSdk 28 de propósito: do 29 em diante o Android proíbe executar
# binários da pasta de dados do app (W^X), e o runtime precisa disso.
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" "$OUT/res.zip" \
  -I "$JAR" \
  --manifest AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 28 \
  --version-code "$(cat VERSION | tr -d .)" --version-name "$(cat VERSION)"

SHA="${GITHUB_SHA:-$(git rev-parse HEAD 2>/dev/null || echo dev)}"
cat > src/br/ryanabcraft/opencodemobile/BuildInfo.java <<EOF
package br.ryanabcraft.opencodemobile;
public class BuildInfo {
    public static final String VERSION = "$(cat VERSION)";
    public static final String SHA = "$SHA";
}
EOF
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 -cp "$JAR" \
  -d "$OUT/classes" $(find src -name '*.java')

"$BT/d8" --lib "$JAR" --min-api 26 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cd "$OUT/dex" && zip -q ../app-unsigned.apk classes.dex && cd ../..
"$BT/zipalign" -f 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"

if [ ! -f debug.keystore ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore debug.keystore \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Ryanabcraft,C=BR" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android \
  --out opencode-mobile.apk "$OUT/app-aligned.apk"
"$BT/apksigner" verify opencode-mobile.apk
ls -lh opencode-mobile.apk
echo "ok: opencode-mobile.apk"
