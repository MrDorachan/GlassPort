#!/usr/bin/env bash
# ほかの開発者のアドオン（開発者向けオプション）の試験。エミュレーターを起動してから
#   bash scripts/addon-test/third-party.sh
#
# 試験のたびに「Example Dev」という提供元の鍵を作り、試験用のアドオン（hello）を example.hello（/x/example.hello）として署名し、
# PC の http で目録を配る。画面を押して、次を確かめる。
# - 開発者向けオプションがオフのときは、ほかの開発者のアドオンを探せない
# - オンにすると（注意の窓のあと）、URL で目録を探し、公開鍵の SHA-256 を見て提供元を登録してインストールできる。/x/example.hello が答える
# - /health にほかの開発者のアドオンは出ない
# - 公式の名前（tuneglance）を名乗るアドオンは入らない。公式と同じ鍵の名前の提供元は登録できない
# - 開発者向けオプションをオフにすると読み込まない。提供元を削除すると読み込まない
# 最後に「NG 0 件」と出れば合格。
set -e
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
PKG=io.github.mrdorachan.evenhubbackend
cd "$(dirname "$0")/../.."
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
PW=test-only-not-secret
OUT=build/addon-test/third-party
WWW=$OUT/www
rm -rf "$OUT"
mkdir -p "$OUT/keys" "$WWW"

echo "== ビルドと、提供元「Example Dev」の鍵 =="
./gradlew --no-daemon -q assembleDebug :testaddon:packAddon 2>&1 | grep -v '^$' | tail -30
./gradlew --no-daemon -q -p addon-signing :cli:installDist
K=$OUT/keys
for n in root dev root2; do printf '%s\n%s\n' "$PW" "$PW" | "$S" keygen --out "$K/$n" >/dev/null 2>&1; done
printf '%s\n' "$PW" | "$S" cert --root-key "$K/root.key.pem" --root-id example-1 --dev-pub "$K/dev.pub" \
  --developer example --name "Example Dev" --addons example.hello,tuneglance --days 3650 --out "$K/cert" >/dev/null 2>&1
# 公式の試験用のルートと同じ鍵の名前（test-root）を名乗る、別の提供元
printf '%s\n' "$PW" | "$S" cert --root-key "$K/root2.key.pem" --root-id test-root --dev-pub "$K/dev.pub" \
  --developer evil --name "Evil" --addons evil.hello --days 3650 --out "$K/cert2" >/dev/null 2>&1

# manifest の名前と URL を書き換えた zip（<id> <prefix> <出力>）
variant() {
  python3 - testaddon/build/addon/testaddon-unsigned.zip "$3" "$1" "$2" <<'EOF'
import json, sys, zipfile
src, dst, aid, prefix = sys.argv[1:5]
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, "w") as zo:
    for info in zi.infolist():
        data = zi.read(info.filename)
        if info.filename == "manifest.json":
            m = json.loads(data); m["id"] = aid; m.pop("prefix", None); m["prefixes"] = [prefix]
            data = json.dumps(m, ensure_ascii=False).encode()
        zo.writestr(info, data)
EOF
}
variant example.hello /x/example.hello "$OUT/hello-unsigned.zip"
variant tuneglance /media "$OUT/fake-tg-unsigned.zip"
variant evil.hello /x/evil.hello "$OUT/evil-unsigned.zip"
mkdir -p "$WWW/a" "$WWW/b" "$WWW/c"
printf '%s\n' "$PW" | "$S" sign --key "$K/dev.key.pem" --pub "$K/dev.pub" --cert "$K/cert" --in "$OUT/hello-unsigned.zip" --out "$WWW/a/example.hello-1.0.0.addon" >/dev/null 2>&1
printf '%s\n' "$PW" | "$S" sign --key "$K/dev.key.pem" --pub "$K/dev.pub" --cert "$K/cert" --in "$OUT/fake-tg-unsigned.zip" --out "$WWW/b/tuneglance-1.0.0.addon" >/dev/null 2>&1
printf '%s\n' "$PW" | "$S" sign --key "$K/dev.key.pem" --pub "$K/dev.pub" --cert "$K/cert2" --in "$OUT/evil-unsigned.zip" --out "$WWW/c/evil.hello-1.0.0.addon" >/dev/null 2>&1
# 目録（<フォルダ> <提供元の名前> <鍵の名前> <ルートの公開鍵> <アドオンのファイル> <id>）
catalog() {
  python3 - "$@" <<'EOF'
import hashlib, json, os, sys
d, name, root_id, pub, f, aid = sys.argv[1:7]
data = open(os.path.join(d, f), "rb").read() if f else b""
addons = [] if not f else [{
    "id": aid, "name": {"en": "Hello (example)", "ja": "Hello（見本）"}, "summary": {"en": "Sample add-on.", "ja": "見本のアドオンです。"},
    "version": "1.0.0", "versionCode": 1, "url": f, "sha256": hashlib.sha256(data).hexdigest(), "size": len(data),
    "developer": "example", "permissions": [], "minBackend": "1.0.0"}]
c = {"schema": 1, "publisher": {"name": name, "rootId": root_id, "rootKey": open(pub).read().strip()}, "addons": addons, "apps": []}
json.dump(c, open(os.path.join(d, "catalog.json"), "w"), ensure_ascii=False, indent=2)
EOF
}
catalog "$WWW/a" "Example Dev" example-1 "$K/root.pub" example.hello-1.0.0.addon example.hello
catalog "$WWW/b" "Example Dev" example-1 "$K/root.pub" tuneglance-1.0.0.addon tuneglance
catalog "$WWW/c" "Evil" test-root "$K/root2.pub" evil.hello-1.0.0.addon evil.hello
FP=$("$S" fingerprint --pub "$K/root.pub" | cut -c1-9)

pkill -f "http.server 8000" 2>/dev/null || true
python3 -m http.server 8000 --bind 127.0.0.1 --directory "$WWW" > "$OUT/http.log" 2>&1 &
SRV=$!
trap 'kill $SRV 2>/dev/null || true' EXIT
sleep 1

echo "== インストールと起動 =="
$ADB wait-for-device
$ADB install -r -g app/build/outputs/apk/debug/app-debug.apk | tail -1
$ADB shell pm clear $PKG >/dev/null
$ADB shell cmd locale set-app-locales $PKG --locales ja-JP
TOKEN=0123456789abcdef0123456789abcdef
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"bridge_enabled\" value=\"true\" /><boolean name=\"setup_done\" value=\"true\" /><string name=\"token\">$TOKEN</string></map>" \
  | $ADB shell run-as $PKG sh -c "'mkdir -p shared_prefs && cat > shared_prefs/backend_prefs.xml'"
$ADB shell am start -n $PKG/.MainActivity >/dev/null
sleep 3
$ADB forward tcp:8770 tcp:8770 >/dev/null

B=http://127.0.0.1:8770
NG=0
check() { if printf '%s' "$3" | grep -qF -- "$2"; then echo "  OK  $1"; else echo "  NG  $1（「$2」が無い）：$(printf '%s' "$3" | head -c 300)"; NG=$((NG+1)); fi; }
nocheck() { if printf '%s' "$3" | grep -qF -- "$2"; then echo "  NG  $1（「$2」がある）"; NG=$((NG+1)); else echo "  OK  $1"; fi; }
body() { curl -s "$@"; }
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
addons() { curl -s -H "X-Backend-Token: $TOKEN" $B/addons; }
dump() { $ADB shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $ADB shell cat /sdcard/ui.xml; }
texts() { dump | python3 -c '
import re,sys,html
for m in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    n=m.group(0)
    t=re.search(r" text=\"([^\"]*)\"", n).group(1)
    if t: print(html.unescape(t))'; }
# tap <文字> [番目]：文字がぴったり同じ部品（content-desc も見る）
tap() {
  local p
  p=$(dump | python3 -c '
import re,sys,html
want=sys.argv[1]; nth=int(sys.argv[2])
hits=[]
for m in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    n=m.group(0)
    t=html.unescape(re.search(r" text=\"([^\"]*)\"", n).group(1))
    d=html.unescape(re.search(r" content-desc=\"([^\"]*)\"", n).group(1))
    if t==want or d==want:
        b=list(map(int,re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n).groups()))
        hits.append(((b[0]+b[2])//2,(b[1]+b[3])//2))
if len(hits)>nth: print(*hits[nth])' "$1" "${2:-0}")
  [ -n "$p" ] || { echo "  NG  「$1」が画面に無い"; NG=$((NG+1)); return; }
  $ADB shell input tap $p
  sleep 2.5
}
# 開発者向けオプションのスイッチ（1 つ目は文字、2 つ目が content-desc のスイッチ）
devswitch() { tap "開発者向けオプション" 1; }
search() { # search <URL>
  $ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 1
  tap "アドオン管理"; tap "アドオンを追加"
  tap "GitHub のリポジトリまたは URL" 1
  # 前に入れた文字を消してから入れる
  $ADB shell input keyevent KEYCODE_MOVE_END $(printf 'KEYCODE_DEL %.0s' $(seq 1 60))
  $ADB shell input text "$1"; sleep 1
  $ADB shell input keyevent KEYCODE_BACK; sleep 1
  tap "検索"; sleep 2
}

echo "== 開発者向けオプションがオフのとき =="
tap "アドオン管理"; tap "アドオンを追加"
T=$(texts)
check "ほかの開発者のアドオンの欄に「開発者向けオプション」" "開発者向けオプション" "$T"
nocheck "URL の欄は出ない" "GitHub のリポジトリまたは URL" "$T"

echo "== 開発者向けオプションをオンにする =="
tap "設定"; tap "開発者向けオプション"
devswitch
check "注意の窓" "開発者向けオプションをオンにしますか？" "$(texts)"
tap "オンにする"
check "信頼する提供元（まだ無い）" "登録している提供元はありません。" "$(texts)"

echo "== URL で探して、提供元を登録してインストール =="
search http://10.0.2.2:8000/a/catalog.json
T=$(texts)
check "提供元の名前" "Example Dev" "$T"
check "未登録" "未登録" "$T"
check "公開鍵の SHA-256" "$FP" "$T"
tap "インストール"
check "登録の確認の窓" "提供元を登録しますか？" "$(texts)"
tap "登録してインストール"; sleep 2
check "入った（ほかの開発者・動いている）" '"id":"example.hello","version":"1.0.0","versionCode":1,"prefixes":["\/x\/example.hello"],"official":false,"enabled":true,"state":"running"' "$(addons)"
check "/x/example.hello が答える" '"addon":"example.hello"' "$(body $B/x/example.hello)"
nocheck "/health の modules に出ない" "example" "$(body $B/health)"
check "取得元を覚えている" "10.0.2.2:8000/a/catalog.json" "$($ADB shell run-as $PKG cat shared_prefs/addon_sources.xml)"

echo "== なりすましは入らない =="
search http://10.0.2.2:8000/b/catalog.json
tap "インストール"
check "公式の名前を名乗るもの：署名を確認できませんでした" "署名を確認できませんでした" "$(texts)"
tap "OK"
nocheck "tuneglance は入っていない" '"id":"tuneglance"' "$(addons)"
search http://10.0.2.2:8000/c/catalog.json
check "鍵の名前が公式と同じ提供元：一覧は出る" "Evil" "$(texts)"
tap "インストール"; tap "登録してインストール"
check "鍵の名前が公式と同じ提供元は登録できない" "この提供元は登録できません" "$(texts)"
tap "OK"
nocheck "evil.hello は入っていない" '"id":"evil.hello"' "$(addons)"

echo "== オフにすると読み込まない =="
$ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 1
tap "設定"; tap "開発者向けオプション"
devswitch; sleep 2
check "/addons に dev_off" '"state":"dev_off"' "$(addons)"
check "/x/example.hello は 404" "404" "$(code $B/x/example.hello)"
devswitch; tap "オンにする"; sleep 2
check "オンに戻すと答える" '"addon":"example.hello"' "$(body $B/x/example.hello)"

echo "== 提供元を削除すると読み込まない =="
check "信頼する提供元に Example Dev" "Example Dev" "$(texts)"
tap "削除"; tap "削除"; sleep 2
check "/addons に rejected" '"id":"example.hello"' "$(addons | grep -o '"id":"example.hello"[^}]*"state":"rejected"')"
check "/x/example.hello は 404" "404" "$(code $B/x/example.hello)"

echo
echo "NG $NG 件"
[ "$NG" -eq 0 ]
