#!/usr/bin/env bash
# TunePort のアドオン（/media）と本体の /device の試験。エミュレーターを起動してから
#   bash scripts/addon-test/tuneglance.sh
#
# - アドオンが無いときは、機能が使えないことを表す応答（{"enabled":false}）
# - アドオンを入れると、/media・/device・/health が決まった項目・決まった並びで返る
# - 一時停止しても曲名が残る。操作（/media/pause など）は read-only
# - 通知へのアクセスを外すと、再生中のものは無し（state none）
# 最後に「NG 0 件」と出れば合格。
set -e
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
PKG=io.github.mrdorachan.evenhubbackend
TP=io.github.mrdorachan.testplayer
cd "$(dirname "$0")/../.."

./gradlew --no-daemon -q assembleDebug 2>&1 | grep -v '^$' | tail -30
$ADB wait-for-device
$ADB install -r -g app/build/outputs/apk/debug/app-debug.apk | tail -1
$ADB install -r -g testplayer/build/outputs/apk/debug/testplayer-debug.apk | tail -1
$ADB shell cmd notification allow_listener $PKG/$PKG.media.MediaAccessService
TOKEN=0123456789abcdef0123456789abcdef
$ADB shell am force-stop $PKG
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"bridge_enabled\" value=\"true\" /><string name=\"token\">$TOKEN</string></map>" \
  | $ADB shell run-as $PKG sh -c "'mkdir -p shared_prefs && cat > shared_prefs/backend_prefs.xml'"
$ADB shell run-as $PKG rm -rf files/addons files/addon-inbox
$ADB shell am start -n $PKG/.MainActivity >/dev/null
sleep 3
$ADB forward tcp:8770 tcp:8770 >/dev/null

B=http://127.0.0.1:8770
NG=0
check() { # check <名前> <期待する文字列> <実際>
  if printf '%s' "$3" | grep -qF -- "$2"; then echo "  OK  $1"; else echo "  NG  $1（「$2」が無い）：$3"; NG=$((NG+1)); fi
}
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
body() { curl -s "$@"; }
# keys <URL>：JSON の項目の名前を並びのまま（入れ子は 名前{…}）
keys() {
  curl -s "$1" | python3 -c '
import json, sys
def k(o):
    return ",".join(n + ("{" + k(v) + "}" if isinstance(v, dict) else "") for n, v in o.items())
print(k(json.loads(sys.stdin.read(), object_pairs_hook=dict)))'
}

echo "== アドオンが無いとき（機能が使えないことを表す応答） =="
check "/media" '{"enabled":false}' "$(body $B/media)"
check "/media/pause" '{"ok":false,"error":"media disabled"}' "$(body $B/media/pause)"
check "/device は本体が返す" '"battery":' "$(body $B/device)"
check "/health の media は false" '"media":false' "$(body $B/health)"
check "/health の modules" '"modules":["device"]' "$(body $B/health)"

echo "== アドオンを入れる =="
R=$(bash scripts/addon-test/push-addon.sh :addons:tuneglance addons/tuneglance)
check "インストール" '"ok":true,"id":"tuneglance","versionCode":1' "$R"
$ADB shell am start -n $TP/.PlayerActivity >/dev/null
sleep 2

echo "== 決まった項目・決まった並び =="
check "/media の項目" "playing,state,package,app,title,artist,album,position,duration,live,speed,canSeek,volume,volumeMax,enabled" "$(keys $B/media)"
check "/device の項目" "battery{level,charging,plugged},network{connected,type},ringer" "$(keys $B/device)"
check "/health の項目" "ok,backend,version,modules,tokenValid,caption,captionRunning,media,mediaAccess" "$(keys $B/health)"
M=$(body $B/media)
check "/media の中身" '"playing":true,"state":"playing","package":"io.github.mrdorachan.testplayer","app":"Test Player","title":"テストの曲 1"' "$M"
check "/media の enabled" '"enabled":true' "$M"
P1=$(printf '%s' "$M" | python3 -c 'import json,sys; print(json.load(sys.stdin)["position"])')
sleep 2
P2=$(body $B/media | python3 -c 'import json,sys; print(json.load(sys.stdin)["position"])')
check "再生位置が進む（$P1 → $P2）" "yes" "$([ "$P2" -gt "$P1" ] && echo yes)"
check "/health の modules（決まった並び）" '"modules":["media","device"]' "$(body $B/health)"
check "/health の media と mediaAccess" '"media":true,"mediaAccess":true' "$(body $B/health)"
check "/device は鍵なしで読める" "200" "$(code $B/device)"
check "/device/x は 404" "404" "$(code $B/device/x)"

echo "== 操作は持たない =="
check "/media/pause" '{"ok":false,"action":"pause","error":"read-only"}' "$(body $B/media/pause)"
check "/media/a/b は 404" "404" "$(code $B/media/a/b)"
check "再生は止まらない" '"state":"playing"' "$(body $B/media)"
check "POST は鍵が要る" "401" "$(code -X POST $B/media)"

echo "== 一時停止しても曲名が残る =="
$ADB shell am start -n $TP/.PlayerActivity --es cmd pause >/dev/null 2>&1
sleep 1
check "paused で曲名あり" '"playing":false,"state":"paused","package":"io.github.mrdorachan.testplayer","app":"Test Player","title":"テストの曲 1"' "$(body $B/media)"
$ADB shell am start -n $TP/.PlayerActivity --es cmd play >/dev/null 2>&1
sleep 1

echo "== 通知へのアクセスを外すと読めない =="
$ADB shell cmd notification disallow_listener $PKG/$PKG.media.MediaAccessService
sleep 1
check "/media は state none" '"playing":false,"state":"none","live":false' "$(body $B/media)"
check "/health の mediaAccess は false" '"mediaAccess":false' "$(body $B/health)"
$ADB shell cmd notification allow_listener $PKG/$PKG.media.MediaAccessService
sleep 1
check "許可し直すと戻る" '"state":"playing"' "$(body $B/media)"

echo "== アドオンを消すと元に戻る =="
$ADB shell am start -W -n $PKG/.addon.DebugAddonActivity --es cmd remove --es id tuneglance >/dev/null
sleep 1
check "/media" '{"enabled":false}' "$(body $B/media)"
check "/device は本体が返す" '"battery":' "$(body $B/device)"

echo
echo "NG $NG 件"
[ "$NG" -eq 0 ]
