#!/usr/bin/env bash
# アドオンを作り、試験用の鍵で署名して、エミュレーター（か USB でつないだ端末）の debug 版の本体に入れる。
#   bash scripts/addon-test/push-addon.sh <Gradle のモジュール> <モジュールのフォルダ>
#   例）bash scripts/addon-test/push-addon.sh :addons:tuneglance addons/tuneglance
# 本体（debug 版）は先に入れておく。入れた結果（result.json）を表示する。
set -e
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
PKG=io.github.mrdorachan.evenhubbackend
cd "$(dirname "$0")/../.."
MOD=$1
DIR=$2
NAME=$(basename "$DIR")
K=addon-signing/testkeys
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
PW=test-only-not-secret
OUT=build/addon-test
mkdir -p "$OUT"

./gradlew --no-daemon -q "$MOD:packAddon" 2>&1 | grep -v '^$' | tail -30
./gradlew --no-daemon -q -p addon-signing :cli:installDist
rm -f "$OUT/$NAME.addon"
printf '%s\n' "$PW" | "$S" sign --key "$K/test-dev.key.pem" --pub "$K/test-dev.pub" --cert "$K/test-dev-cert" \
  --in "$DIR/build/addon/$NAME-unsigned.zip" --out "$OUT/$NAME.addon" 2>/dev/null

$ADB push "$OUT/$NAME.addon" /data/local/tmp/ >/dev/null
$ADB shell "run-as $PKG sh -c 'mkdir -p files/addon-inbox && cat /data/local/tmp/$NAME.addon > files/addon-inbox/$NAME.addon'"
$ADB shell rm /data/local/tmp/"$NAME.addon"
$ADB shell am start -W -n $PKG/.addon.DebugAddonActivity --es cmd install >/dev/null
sleep 1
$ADB shell run-as $PKG cat files/addon-inbox/result.json | tr -d '\n '
echo
