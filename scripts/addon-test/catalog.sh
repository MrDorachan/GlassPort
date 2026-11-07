#!/usr/bin/env bash
# 目録からの取得の試験（エミュレーター）。PC で試験用の目録を http で配り、debug 版をそこに向けて、画面を押して確かめる。
#   エミュレーターを起動してから  bash scripts/addon-test/catalog.sh
#
# - 画面の［インストール］で、目録から取得して入る（/media が答える）
# - 目録の版が上がると「アップデートあり」になり、［アップデート］で上がる。設定は残る
# - 取得したファイルが目録の SHA-256 と違う・中身が書き換えられているものは入らない（窓が出て、前の版のまま）
# - 失効の一覧（試験用のルート鍵で署名）に入った版は止まる（/media は {"enabled":false}）
# - 目録が取れないときは「確認できませんでした」
# 最後に「NG 0 件」と出れば合格。
set -e
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
PKG=io.github.mrdorachan.evenhubbackend
cd "$(dirname "$0")/../.."
K=addon-signing/testkeys
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
PW=test-only-not-secret
OUT=build/addon-test/catalog
WWW=$OUT/www
rm -rf "$OUT"
mkdir -p "$OUT"

echo "== ビルド =="
./gradlew --no-daemon -q assembleDebug :addons:tuneglance:packAddon 2>&1 | grep -v '^$' | tail -30
./gradlew --no-daemon -q -p addon-signing :cli:installDist
V1=addons/tuneglance/build/addon/tuneglance-unsigned.zip
# 版だけを上げた zip（<版> <versionCode>）
bump() {
  python3 - "$V1" "$OUT/tuneglance-$1-unsigned.zip" "$1" "$2" <<'EOF'
import json, sys, zipfile
src, dst, ver, code = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, "w") as zo:
    for info in zi.infolist():
        data = zi.read(info.filename)
        if info.filename == "manifest.json":
            m = json.loads(data); m["version"] = ver; m["versionCode"] = code
            data = json.dumps(m, ensure_ascii=False, indent=2).encode()
        zo.writestr(info, data)
EOF
}
bump 1.0.1 2
bump 1.0.2 3
# 目録を作り直す（<署名する前の zip>）
publish() {
  rm -rf "$WWW"
  bash scripts/addon-test/make-test-catalog.sh "$WWW" "$1"
}
publish "$V1"

pkill -f "http.server 8000" 2>/dev/null || true
python3 -m http.server 8000 --bind 127.0.0.1 --directory "$WWW/test-catalog" > "$OUT/http.log" 2>&1 &
SRV=$!
trap 'kill $SRV 2>/dev/null || true' EXIT
sleep 1

echo "== インストールと起動（最初の案内は済んだことにする） =="
$ADB wait-for-device
$ADB install -r -g app/build/outputs/apk/debug/app-debug.apk | tail -1
$ADB install -r -g testplayer/build/outputs/apk/debug/testplayer-debug.apk | tail -1
$ADB shell pm clear $PKG >/dev/null
$ADB shell cmd locale set-app-locales $PKG --locales ja-JP
$ADB shell cmd notification allow_listener $PKG/$PKG.media.MediaAccessService
TOKEN=0123456789abcdef0123456789abcdef
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"bridge_enabled\" value=\"true\" /><boolean name=\"setup_done\" value=\"true\" /><string name=\"token\">$TOKEN</string></map>" \
  | $ADB shell run-as $PKG sh -c "'mkdir -p shared_prefs && cat > shared_prefs/backend_prefs.xml'"
$ADB shell am start -n io.github.mrdorachan.testplayer/.PlayerActivity >/dev/null
$ADB shell am start -n $PKG/.MainActivity >/dev/null
sleep 3
$ADB forward tcp:8770 tcp:8770 >/dev/null
# エミュレーターから見た PC（エミュレーターを動かしている側の 127.0.0.1）は 10.0.2.2

B=http://127.0.0.1:8770
NG=0
check() {
  if printf '%s' "$3" | grep -qF -- "$2"; then echo "  OK  $1"; else echo "  NG  $1（「$2」が無い）：$3"; NG=$((NG+1)); fi
}
body() { curl -s "$@"; }
addons() { curl -s -H "X-Backend-Token: $TOKEN" $B/addons; }
debugcmd() { # debugcmd <cmd> [url] → result.json
  $ADB shell am start -W -n $PKG/.addon.DebugAddonActivity --es cmd "$1" ${2:+--es url "$2"} >/dev/null
  sleep 2
  $ADB shell run-as $PKG cat files/addon-inbox/result.json | tr -d '\n '
}
dump() { $ADB shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $ADB shell cat /sdcard/ui.xml; }
texts() { dump | python3 -c '
import re,sys,html
for m in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    t=re.search(r" text=\"([^\"]*)\"", m.group(0)).group(1)
    if t: print(html.unescape(t))'; }
tap() { # tap <文字>（最初に見つかったもの）
  local p
  p=$(dump | python3 -c '
import re,sys,html
want=sys.argv[1]
for m in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    n=m.group(0)
    cd=re.search(r" content-desc=\"([^\"]*)\"", n)
    if html.unescape(re.search(r" text=\"([^\"]*)\"", n).group(1))==want or (cd and html.unescape(cd.group(1))==want):
        b=list(map(int,re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n).groups()))
        print((b[0]+b[2])//2,(b[1]+b[3])//2); break' "$1")
  [ -n "$p" ] || { echo "  NG  「$1」が画面に無い"; NG=$((NG+1)); return; }
  $ADB shell input tap $p
  sleep 3
}
open_add() { # アドオン管理 → アドオンを追加
  $ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 1
  tap "アドオン管理"; tap "アドオンを追加"
}

echo "== PC の目録に切り替える =="
check "目録を取得" '"ok":true,"addons":1' "$(debugcmd catalog http://10.0.2.2:8000/)"
check "入れる前の /media" '{"enabled":false}' "$(body $B/media)"

echo "== 画面の［インストール］で入る =="
open_add
check "アドオンを追加に PC の目録の場所" "10.0.2.2:8000" "$(texts)"
tap "インストール"
check "入った（版 1）" '"id":"tuneglance","version":"1.0.0","versionCode":1' "$(addons)"
check "/media が答える" '"enabled":true' "$(body $B/media)"
check "PC から取得した" "GET /tuneglance-1.0.0.addon" "$(cat "$OUT/http.log")"

echo "== アップデート =="
publish "$OUT/tuneglance-1.0.1-unsigned.zip"
check "目録を取り直す" '"ok":true' "$(debugcmd refresh)"
check "アップデートあり" '"updateAvailable":true' "$(addons)"
$ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 1
tap "アドオン管理"
check "アドオン管理に「アップデートあり」" "アップデートあり" "$(texts)"
tap "アドオンを追加"
tap "アップデート"
check "版 2 に上がった" '"version":"1.0.1","versionCode":2' "$(addons)"
check "アップデートあり が消えた" '"updateAvailable":false' "$(addons)"
check "/media が答える" '"enabled":true' "$(body $B/media)"

echo "== 目録の SHA-256 と違うものは入らない =="
publish "$OUT/tuneglance-1.0.2-unsigned.zip"
python3 - "$WWW/test-catalog/catalog.json" <<'EOF'
import json, sys
p = sys.argv[1]; c = json.load(open(p)); c["addons"][0]["sha256"] = "0" * 64
json.dump(c, open(p, "w"), ensure_ascii=False, indent=2)
EOF
debugcmd refresh >/dev/null
open_add
tap "アップデート"
check "窓：一致しませんでした" "アドオンの一覧の内容と一致しませんでした" "$(texts)"
tap "OK"
check "版 2 のまま" '"versionCode":2' "$(addons)"

echo "== 中身を書き換えたもの（SHA-256 は合わせる）は入らない =="
publish "$OUT/tuneglance-1.0.2-unsigned.zip"
python3 - "$WWW/test-catalog" <<'EOF'
import hashlib, io, json, os, sys, zipfile
d = sys.argv[1]
f = os.path.join(d, "tuneglance-1.0.2.addon")
buf = io.BytesIO()
with zipfile.ZipFile(f) as zi, zipfile.ZipFile(buf, "w") as zo:
    for info in zi.infolist():
        data = zi.read(info.filename)
        if info.filename == "classes.dex":
            b = bytearray(data); b[len(b) // 2] ^= 1; data = bytes(b)
        zo.writestr(info, data)
open(f, "wb").write(buf.getvalue())
p = os.path.join(d, "catalog.json"); c = json.load(open(p))
c["addons"][0]["sha256"] = hashlib.sha256(buf.getvalue()).hexdigest(); c["addons"][0]["size"] = len(buf.getvalue())
json.dump(c, open(p, "w"), ensure_ascii=False, indent=2)
EOF
debugcmd refresh >/dev/null
open_add
tap "アップデート"
check "窓：署名を確認できませんでした" "署名を確認できませんでした" "$(texts)"
tap "OK"
check "版 2 のまま" '"versionCode":2' "$(addons)"
check "/media は答える" '"enabled":true' "$(body $B/media)"

echo "== 失効の一覧に入れた版は止まる =="
publish "$OUT/tuneglance-1.0.1-unsigned.zip"
printf '%s\n' "$PW" | "$S" revoke --root-key "$K/test-root.key.pem" --root-id test-root --dir "$WWW/test-catalog" --addon tuneglance@2 >/dev/null 2>&1
check "目録と失効の一覧を取り直す" '"ok":true' "$(debugcmd refresh)"
check "/addons に revoked" '"state":"revoked"' "$(addons)"
check "/media は使えません" '{"enabled":false}' "$(body $B/media)"
$ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 1
tap "アドオン管理"
tap "TunePort"
check "画面：無効にされました" "このアドオンは提供元によって無効にされました" "$(texts)"
$ADB shell am force-stop $PKG
$ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 3
check "起動し直しても止まったまま" '"state":"revoked"' "$(addons)"

echo "== 目録が取れないとき =="
kill $SRV; sleep 1
check "取得できない" '"ok":false' "$(debugcmd refresh)"
$ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 1
tap "アドオン管理"
tap "アップデートを確認"
check "「確認できませんでした」" "アップデートを確認できませんでした" "$(texts)"

debugcmd catalog default >/dev/null
echo
echo "NG $NG 件"
[ "$NG" -eq 0 ]
