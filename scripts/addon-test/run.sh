#!/usr/bin/env bash
# アドオンの読み込みの試験（エミュレーターか、USB でつないだ端末）。
#   エミュレーターを起動してから  bash scripts/addon-test/run.sh
#
# 試験用のアドオン（testaddon/、id hello、/hello）を試験用の鍵で署名し、debug 版の本体に PC から送って、
#  - 正しいものは入り、/hello に答える。設定が残る。POST は鍵が要る
#  - 中身を 1 バイト書き換えたもの・信頼していないルートの証明書のものは入らない
#  - 入れたあとでファイルを書き換えると、読み込むときに止まる
#  - アドオンが例外を投げても、本体（/health・/media）は動き続ける
#  - 消すと /hello は 404
# を確かめる。最後に「NG 0 件」と出れば合格。
set -e
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
PKG=io.github.mrdorachan.evenhubbackend
cd "$(dirname "$0")/../.."

K=addon-signing/testkeys
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
PW=test-only-not-secret
OUT=build/addon-test
rm -rf "$OUT"
mkdir -p "$OUT"

echo "== ビルド =="
./gradlew --no-daemon -q assembleDebug :testaddon:packAddon 2>&1 | grep -v '^$' | tail -30
./gradlew --no-daemon -q -p addon-signing :cli:installDist

echo "== 署名（正しいもの・書き換えたもの・信頼していないルートのもの） =="
printf '%s\n%s\n' "$PW" "$PW" | "$S" sign --key "$K/test-dev.key.pem" --pub "$K/test-dev.pub" \
  --cert "$K/test-dev-cert" --in testaddon/build/addon/testaddon-unsigned.zip --out "$OUT/hello-1.0.0.addon" 2>/dev/null
"$S" verify --root "$K/test-root.pub" --root-id test-root --in "$OUT/hello-1.0.0.addon"

# 中身（classes.dex）の 1 バイトを書き換える（署名はそのまま）
python3 - "$OUT/hello-1.0.0.addon" "$OUT/tampered.addon" <<'EOF'
import sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, "w") as zo:
    for info in zi.infolist():
        data = zi.read(info.filename)
        if info.filename == "classes.dex":
            b = bytearray(data); b[len(b) // 2] ^= 1; data = bytes(b)
        zo.writestr(info, data)
EOF

# 同じ名前（test-root）を名乗る、別のルートの鍵で出した証明書
F=$OUT/fake
mkdir -p "$F"
printf '%s\n%s\n' "$PW" "$PW" | "$S" keygen --out "$F/root" >/dev/null 2>&1
printf '%s\n' "$PW" | "$S" cert --root-key "$F/root.key.pem" --root-id test-root --dev-pub "$K/test-dev.pub" \
  --developer test --name "Fake" --addons hello --days 3650 --out "$F/cert" >/dev/null 2>&1
printf '%s\n' "$PW" | "$S" sign --key "$K/test-dev.key.pem" --pub "$K/test-dev.pub" --cert "$F/cert" \
  --in testaddon/build/addon/testaddon-unsigned.zip --out "$OUT/fake-root.addon" >/dev/null 2>&1

# 版の番号だけを 2 にしたもの（古い版に戻せないことの試験）
python3 - testaddon/build/addon/testaddon-unsigned.zip "$OUT/v2-unsigned.zip" <<'EOF'
import sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst, "w") as zo:
    for info in zi.infolist():
        data = zi.read(info.filename)
        if info.filename == "manifest.json":
            data = data.replace(b'"versionCode": 1', b'"versionCode": 2').replace(b'"version": "1.0.0"', b'"version": "1.0.1"')
        zo.writestr(info, data)
EOF
printf '%s\n' "$PW" | "$S" sign --key "$K/test-dev.key.pem" --pub "$K/test-dev.pub" --cert "$K/test-dev-cert" \
  --in "$OUT/v2-unsigned.zip" --out "$OUT/hello-1.0.1.addon" >/dev/null 2>&1

echo "== インストールと起動 =="
$ADB wait-for-device
$ADB install -r -g app/build/outputs/apk/debug/app-debug.apk | tail -1
TOKEN=0123456789abcdef0123456789abcdef
$ADB shell am force-stop $PKG
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"bridge_enabled\" value=\"true\" /><string name=\"token\">$TOKEN</string></map>" \
  | $ADB shell run-as $PKG sh -c "'mkdir -p shared_prefs && cat > shared_prefs/backend_prefs.xml'"
$ADB shell run-as $PKG rm -rf files/addons files/addon-inbox shared_prefs/addon.hello.xml
$ADB shell am start -n $PKG/.MainActivity >/dev/null
sleep 3
$ADB forward tcp:8770 tcp:8770 >/dev/null

NG=0
# check <名前> <期待する文字列> <実際>
check() {
  if printf '%s' "$3" | grep -qF -- "$2"; then echo "  OK  $1"; else echo "  NG  $1（「$2」が無い）：$3"; NG=$((NG+1)); fi
}
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
body() { curl -s "$@"; }
B=http://127.0.0.1:8770

# send <ファイル>…：PC から送って入れる。結果（result.json）を返す
send() {
  for f in "$@"; do
    $ADB push "$f" /data/local/tmp/ >/dev/null
    $ADB shell "run-as $PKG sh -c 'mkdir -p files/addon-inbox && cat /data/local/tmp/$(basename "$f") > files/addon-inbox/$(basename "$f")'"
    $ADB shell rm /data/local/tmp/"$(basename "$f")"
  done
  $ADB shell am start -W -n $PKG/.addon.DebugAddonActivity --es cmd install >/dev/null
  sleep 1
  $ADB shell run-as $PKG cat files/addon-inbox/result.json | tr -d '\n '
}
debugcmd() { # debugcmd <cmd> [id]
  $ADB shell am start -W -n $PKG/.addon.DebugAddonActivity --es cmd "$1" ${2:+--es id "$2"} >/dev/null
  sleep 1
}

echo "== 入れる前 =="
check "/hello は 404" "404" "$(code $B/hello)"
check "/media は答える" "200" "$(code $B/media)"

echo "== 書き換えたもの・信頼していないルートのものは入らない =="
R=$(send "$OUT/tampered.addon" "$OUT/fake-root.addon")
check "1 バイト書き換えたもの" '"file":"tampered.addon","ok":false,"reason":"ADDON_SIGNATURE_INVALID"' "$R"
check "別のルートの証明書のもの" '"file":"fake-root.addon","ok":false,"reason":"CERT_SIGNATURE_INVALID"' "$R"
check "/hello は 404 のまま" "404" "$(code $B/hello)"

echo "== 正しいものは入る =="
R=$(send "$OUT/hello-1.0.0.addon")
check "インストール" '"ok":true,"id":"hello","versionCode":1' "$R"
check "GET /hello が答える" '"message":"hello from add-on","count":0' "$(body $B/hello)"
check "/health の modules に hello" '"hello"' "$(body $B/health | grep -o '"modules":\[[^]]*\]')"
check "/health にアドオンの項目" '"hello":true' "$(body $B/health)"
check "GET /addons は鍵が要る" "401" "$(code $B/addons)"
check "GET /addons（鍵あり）" '"id":"hello","version":"1.0.0","versionCode":1,"prefixes":["\/hello"],"official":true,"enabled":true,"state":"running"' "$(body -H "X-Backend-Token: $TOKEN" $B/addons)"
check "POST /hello/count は鍵が要る" "401" "$(code -X POST $B/hello/count)"
check "POST /hello/count（鍵あり）" '"count":1' "$(body -X POST -H "X-Backend-Token: $TOKEN" $B/hello/count)"
check "設定が残る" '"count":1' "$(body $B/hello)"
check "知らない URL は 404" "404" "$(code $B/hello/nope)"
check "CORS が付く" "access-control-allow-origin: *" "$(curl -s -i $B/hello | tr 'A-Z' 'a-z')"

echo "== 古い版は入らない =="
check "同じ版の入れ直しは受ける" '"ok":true' "$(send "$OUT/hello-1.0.0.addon")"
check "新しい版（2）に上げる" '"ok":true,"id":"hello","versionCode":2' "$(send "$OUT/hello-1.0.1.addon")"
check "上げても設定は残る" '"count":1' "$(body $B/hello)"
check "古い版（1）には戻せない" '"ok":false,"reason":"DOWNGRADE"' "$(send "$OUT/hello-1.0.0.addon")"
check "/addons は版 2" '"versionCode":2' "$(body -H "X-Backend-Token: $TOKEN" $B/addons)"
check "古い版のファイルは消えている" "No such file" "$($ADB shell run-as $PKG ls files/addons/hello/1 2>&1)"

echo "== アドオンが例外を投げても本体は止まらない =="
check "/hello/boom は 500" "500" "$(code $B/hello/boom)"
check "止めたアドオンは 503" "503" "$(code $B/hello)"
check "/health は動く" '"ok":true' "$(body $B/health)"
check "/media は動く" "200" "$(code $B/media)"
check "/addons に failed" '"state":"failed"' "$(body -H "X-Backend-Token: $TOKEN" $B/addons)"
debugcmd reload
check "読み込み直すと戻る" '"count":1' "$(body $B/hello)"

echo "== 入れたあとでファイルを書き換えると、読み込むときに止まる =="
# 入っているファイルを、classes.dex を 1 バイト書き換えたものに差し替える
F_IN=files/addons/hello/2/addon.zip
$ADB push "$OUT/tampered.addon" /data/local/tmp/ >/dev/null
$ADB shell "run-as $PKG sh -c 'chmod u+w $F_IN && cat /data/local/tmp/tampered.addon > $F_IN && chmod a-w $F_IN'"
$ADB shell rm /data/local/tmp/tampered.addon
debugcmd reload
check "/hello は 404" "404" "$(code $B/hello)"
check "/addons に rejected" '"state":"rejected"' "$(body -H "X-Backend-Token: $TOKEN" $B/addons)"
check "/health の modules に hello が無い（本体の device だけ）" '"modules":["device"]' "$(body $B/health)"

echo "== 消す =="
send "$OUT/hello-1.0.1.addon" >/dev/null
check "入れ直すと答える" '"ok":true' "$(body $B/hello)"
debugcmd remove hello
check "消すと /hello は 404" "404" "$(code $B/hello)"
check "/addons が空" '{"addons":[]}' "$(body -H "X-Backend-Token: $TOKEN" $B/addons)"

echo "== 再起動しても読み込む =="
send "$OUT/hello-1.0.0.addon" >/dev/null
$ADB shell am force-stop $PKG
$ADB shell am start -n $PKG/.MainActivity >/dev/null
sleep 3
$ADB forward tcp:8770 tcp:8770 >/dev/null
check "起動し直したあとも /hello が答える" '"message":"hello from add-on","count":0' "$(body $B/hello)"
debugcmd remove hello

echo
echo "NG $NG 件"
[ "$NG" -eq 0 ]
