#!/usr/bin/env bash
# Gera o APK do Acervo Esotérico. Uso: ./build_apk.sh [versionName] [versionCode] [saida.apk]
# A chave de assinatura (acervo.keystore) é gerada uma vez e reutilizada sempre:
# trocar a chave faz o Android recusar instalar por cima da versão anterior.
set -e
export JAVA_HOME=$HOME/workspace/tools/jdk17
export PATH=$JAVA_HOME/bin:$PATH
SDK=$HOME/workspace/tools/android-sdk
BT=$SDK/build-tools/34.0.0
PROJ=$(cd "$(dirname "$0")" && pwd)
WORK=$PROJ/build
VERSION_NAME=${1:-1.0.0}
VERSION_CODE=${2:-1}
OUT=${3:-$HOME/workspace/your_files/acervo-esoterico/acervo-esoterico-v$VERSION_NAME.apk}
KEYSTORE=$PROJ/acervo.keystore
mkdir -p "$(dirname "$OUT")"
# Ícones viajam no repositório como texto base64; restaura os PNG se faltarem.
for f in "$PROJ"/icons-base64/mipmap-*.txt; do
  d="$PROJ/app/src/main/res/$(basename "$f" .txt)"
  mkdir -p "$d"
  [ -f "$d/ic_launcher.png" ] || base64 -d "$f" > "$d/ic_launcher.png"
done
rm -rf "$WORK"; mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/compiled"
"$BT/aapt2" compile --dir "$PROJ/app/src/main/res" -o "$WORK/compiled/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" \
  -I "$SDK/platforms/android-34/android.jar" \
  --manifest "$PROJ/app/src/main/AndroidManifest.xml" \
  -A "$PROJ/app/src/main/assets" \
  --java "$WORK/gen" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  "$WORK/compiled/res.zip"
javac -encoding UTF-8 -source 8 -target 8 -classpath "$SDK/platforms/android-34/android.jar" \
  -d "$WORK/classes" $(find "$PROJ/app/src/main/java" "$WORK/gen" -name '*.java') 2>/dev/null
"$BT/d8" --min-api 24 --output "$WORK" $(find "$WORK/classes" -name '*.class')
cd "$WORK" && python3 -c "import zipfile; z=zipfile.ZipFile('unsigned.apk','a',zipfile.ZIP_DEFLATED); z.write('classes.dex'); z.close()"
"$BT/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ ! -f "$KEYSTORE" ]; then
  PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
  echo "$PASS" > "$PROJ/.keystore-pass"; chmod 600 "$PROJ/.keystore-pass"
  keytool -genkeypair -keystore "$KEYSTORE" -storepass "$PASS" -keypass "$PASS" \
    -alias acervo -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Acervo Esoterico,O=Splendor,C=BR" >/dev/null 2>&1
  chmod 600 "$KEYSTORE"
fi
PASS=$(cat "$PROJ/.keystore-pass")
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$PASS" --key-pass "pass:$PASS" \
  --out "$OUT" "$WORK/aligned.apk"
"$BT/apksigner" verify "$OUT"
ls -lh "$OUT"
