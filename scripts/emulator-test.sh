#!/usr/bin/env bash
# エミュレーター（または USB でつないだ端末）で、ビルド → インストール → 許可 → API の確認を順に行う。
# 使い方：エミュレーターを起動してから  bash scripts/emulator-test.sh
set -e
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
PKG=io.github.mrdorachan.evenhubbackend
cd "$(dirname "$0")/.."

./gradlew --no-daemon -q assembleDebug 2>&1 | grep -v '^$' | tail -30
$ADB wait-for-device
$ADB install -r -g app/build/outputs/apk/debug/app-debug.apk | tail -1
$ADB install -r -g testplayer/build/outputs/apk/debug/testplayer-debug.apk | tail -1
$ADB shell cmd notification allow_listener $PKG/$PKG.media.MediaAccessService

# スイッチを ON にした状態を書き込み、画面を開く（onResume でサービスが起動する）。鍵は試験用の値にする
TOKEN=0123456789abcdef0123456789abcdef
$ADB shell am force-stop $PKG
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"bridge_enabled\" value=\"true\" /><string name=\"token\">$TOKEN</string></map>" \
  | $ADB shell run-as $PKG sh -c "'mkdir -p shared_prefs && cat > shared_prefs/backend_prefs.xml'"
# /media は TunePort のアドオンが受け持つ（/device は本体）。試験用の鍵で署名して入れる
echo "tuneglance: $(bash scripts/addon-test/push-addon.sh :addons:tuneglance addons/tuneglance)"
$ADB shell am force-stop $PKG
$ADB shell am start -n $PKG/.MainActivity >/dev/null
$ADB shell am start -n io.github.mrdorachan.testplayer/.PlayerActivity >/dev/null
sleep 3
$ADB forward tcp:8770 tcp:8770 >/dev/null

get() { # get <パス> [curl の追加引数…]
  local p=$1; shift
  echo "GET $p $*"
  curl -s -i "$@" "http://127.0.0.1:8770$p" | grep -iE '^(HTTP|access-control-allow-origin|cache-control)|^\{'
  sleep 0.5
}

echo "== 読み取り（鍵なし） =="
get /health
get /media
sleep 2
get /media   # position が 2 秒ほど進んでいること
get /device

echo "== 操作は持たない（read-only が返り、再生は止まらない） =="
get /media/pause
get /media/next
get /media   # playing のまま、曲も同じ
get /nope

echo "== イヤホンなどで一時停止したとき（再生アプリ側で一時停止） =="
$ADB shell am start -n io.github.mrdorachan.testplayer/.PlayerActivity --es cmd pause >/dev/null
sleep 1
get /media   # paused で、曲名は出たまま
$ADB shell am start -n io.github.mrdorachan.testplayer/.PlayerActivity --es cmd play >/dev/null
sleep 1

echo "== 鍵：GET 以外（書き込み・操作）は鍵が要る =="
get /device -X POST
get /device -X POST -H "X-Backend-Token: wrong"
get /device -X POST -H "X-Backend-Token: $TOKEN"
get /device -X POST -H "Authorization: Bearer $TOKEN"
get "/device?token=$TOKEN" -X POST
get /health -H "X-Backend-Token: $TOKEN"
