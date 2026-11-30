#!/usr/bin/env bash
# KeyPort のアドオン（id keyport、/keyport）の試験。エミュレーターで、アプリのペアリングと登録 API ごとの許可・
# 認証の種類・読み書き・キャッシュ・失敗・mTLS・失敗の文に秘密が出ないこと・保存の暗号化を確かめる。
#   bash scripts/addon-test/keyport.sh
#
# 使うエミュレーター：ANDROID_SERIAL（指定が無ければ AVD「${KEYPORT_AVD:-g2test}」をポート 5560 で起動して使う）。
# 本体のデータを消すので、エミュレーターだけで動かす。
# PC 側のポート：KeyPort への転送 18770（KEYPORT_PORT）、試験の相手 8790（http）・8791（https、mTLS）。
# 試験の相手は scripts/addon-test/keyport/server.cjs、試験用の証明書は同じフォルダの pki.sh が作る（pki/ はコミットしない）。
# 最後に「PASS n / FAIL 0」と出れば合格。
set -u
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
PKG=io.github.mrdorachan.evenhubbackend
cd "$(dirname "$0")/../.."
source ~/.nvm/nvm.sh >/dev/null 2>&1 || true
T=scripts/addon-test/keyport
WD=build/addon-test/keyport
HP=${KEYPORT_PORT:-18770}
SHOTS=${SHOTS:-$WD/shots}; mkdir -p "$SHOTS"

# ── エミュレーター ──
if [ -z "${ANDROID_SERIAL:-}" ]; then
  export ANDROID_SERIAL=emulator-5560
  if ! $ADB devices | grep -q "^$ANDROID_SERIAL.device$"; then
    nohup $ANDROID_HOME/emulator/emulator -avd "${KEYPORT_AVD:-g2test}" -port 5560 -no-window -no-audio -gpu swiftshader_indirect \
      -no-boot-anim -cores 2 -memory 2048 -no-snapshot-save > $WD/emu.log 2>&1 &
    $ADB wait-for-device
    until [ "$($ADB shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 2; done
  fi
fi
echo "== エミュレーター：$ANDROID_SERIAL =="

case "$ANDROID_SERIAL" in emulator-*) ;; *) echo "エミュレーターだけで動かします（ANDROID_SERIAL でエミュレーターを選んでください）"; exit 1 ;; esac
bash $T/pki.sh
./gradlew --no-daemon -q assembleDebug 2>&1 | grep -v '^$' | grep -v '^w:' | tail -30
$ADB install -r -g app/build/outputs/apk/debug/app-debug.apk | tail -1
TOKEN=0123456789abcdef0123456789abcdef
$ADB shell am force-stop $PKG
$ADB shell pm clear $PKG >/dev/null
# 画面の文は日本語で確かめる（エミュレーターの言語が英語でも）
$ADB shell cmd locale set-app-locales $PKG --locales ja-JP
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"bridge_enabled\" value=\"true\" /><boolean name=\"setup_done\" value=\"true\" /><string name=\"token\">$TOKEN</string></map>" \
  | $ADB shell run-as $PKG sh -c "'mkdir -p shared_prefs && cat > shared_prefs/backend_prefs.xml'"
INST=$(bash scripts/addon-test/push-addon.sh :addons:keyport addons/keyport)
echo "keyport: $INST"
$ADB shell am force-stop $PKG
$ADB shell am start -n $PKG/.MainActivity >/dev/null
sleep 3
$ADB forward tcp:$HP tcp:8770 >/dev/null
pkill -f "$T/server.cjs"; node $T/server.cjs > $WD/server.log 2>&1 &
sleep 1

imp() { # 登録 API の JSON を登録する（debug 版だけの登録口）
  local b64=$(printf '%s' "$1" | base64 -w0)
  $ADB shell am start -n $PKG/.addon.DebugSubmitActivity --es addon keyport --es action import --es json "b64:$b64" >/dev/null; sleep 1.2
}
P12=$(base64 -w0 $T/pki/client.p12)
CA=$(jq -Rs . < $T/pki/ca.crt)
# t1：前の形（Cloudflare Access。API キーに移る）。前の形の Origin の許可の項目は、もう使わない
imp '{"id":"t1","baseUrl":"http://10.0.2.2:8790/api","methods":["GET","POST","PUT","DELETE"],"auth":"cf-access","authName":"id-123","secret":"sec-456","origins":["*"],"cacheSec":300}'
imp '{"id":"answer","label":"答えを書き込む","description":"試験の相手に答えを書く","baseUrl":"http://10.0.2.2:8790/ans","methods":["GET","PATCH"],"auth":"bearer","secret":"tok-ans","cacheSec":300}'
imp '{"id":"t2","baseUrl":"http://10.0.2.2:8790","auth":"bearer","secret":"tok-789"}'
imp '{"id":"t3","baseUrl":"http://10.0.2.2:8790","auth":"basic","authName":"user","secret":"pass"}'
imp '{"id":"t4","baseUrl":"http://10.0.2.2:8790","auth":"header","authName":"X-API-Key","secret":"abc","cacheSec":0}'
imp '{"id":"t5","baseUrl":"http://10.0.2.2:8790/k","auth":"apikey","keys":[{"in":"header","name":"X-Extra","value":"hv-5"},{"in":"query","name":"appid","value":"qv-5"}],"cacheSec":0}'
imp '{"id":"t6","baseUrl":"http://10.0.2.2:8790/h","auth":"bearer","secret":"tok-6","headers":[{"name":"Notion-Version","value":"2026-03-11"}],"passHeaders":["X-Trace-*"],"cacheSec":0}'
imp '{"id":"t7","baseUrl":"http://10.0.2.2:8790/r","auth":"none","returnHeaders":["ETag","X-Upstream-*"],"readSec":1,"maxMb":1,"cacheSec":0}'
# q1・q2：クエリの API キー。q1 は閉じたポート（つながらない）、q2 は 1 秒で読み込みを打ち切る
imp '{"id":"q1","baseUrl":"http://10.0.2.2:1/k","auth":"apikey","keys":[{"in":"query","name":"appid","value":"qv-secret-123"}],"connectSec":2,"cacheSec":0}'
imp '{"id":"q2","baseUrl":"http://10.0.2.2:8790/k","auth":"apikey","keys":[{"in":"query","name":"appid","value":"qv-secret-456"}],"readSec":1,"cacheSec":0}'
imp "{\"id\":\"m1\",\"baseUrl\":\"https://10.0.2.2:8791\",\"auth\":\"none\",\"certP12\":\"$P12\",\"certPassword\":\"test\",\"caPem\":$CA}"
imp "{\"id\":\"m2\",\"baseUrl\":\"https://10.0.2.2:8791\",\"auth\":\"none\",\"caPem\":$CA}"
imp "{\"id\":\"m3\",\"baseUrl\":\"https://10.0.2.2:8791\",\"auth\":\"none\",\"certP12\":\"$P12\",\"certPassword\":\"test\"}"
$ADB shell am start -n $PKG/.MainActivity >/dev/null

R=http://127.0.0.1:$HP/keyport
TK="X-Backend-Token: $TOKEN"
pass=0; fail=0
check() { # 名前 期待（grep -E） 実際
  if printf '%s' "$3" | grep -qE -- "$2"; then pass=$((pass+1)); echo "PASS $1"; else fail=$((fail+1)); echo "FAIL $1"; echo "     期待: $2"; echo "     実際: $(printf '%s' "$3" | head -c 400)"; fi
}
req() { curl -s -i -m 20 "$@" | tr -d '\r'; }
body() { curl -s -m 20 "$@"; }
b64u() { printf '%s' "$1" | base64 -w0 | tr '+/' '-_' | tr -d '='; }
uitext() { $ADB shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $ADB shell cat /sdcard/ui.xml | tr -d '\r' | grep -o 'text="[^"]*"' | sed 's/text="//;s/"$//'; }
tap() { # 文字が $1 で始まる最初の部品を押す
  $ADB shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  local xy
  xy=$($ADB shell cat /sdcard/ui.xml | tr -d '\r' | sed 's/<node /\n<node /g' | grep "text=\"$1" | grep -o 'bounds="[^"]*"' | head -1 \
    | sed -E 's/.*\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\].*/\1 \2 \3 \4/' | awk '{print int(($1+$3)/2), int(($2+$4)/2)}')
  [ -n "$xy" ] && $ADB shell input tap $xy || echo "     （押せなかった：$1）"
  sleep 2
}
waitui() { for i in 1 2 3 4 5 6 7 8 9 10; do uitext | tr '\n' ' ' | grep -qE -- "$1" && return 0; sleep 1; done; return 1; }

check "KeyPort が公式のアドオンとして入った" '"ok":true,"id":"keyport"' "$INST"

# ── 一覧（本体のアクセスキー）と知らない名前 ──
check "一覧は本体のアクセスキーが要る" '^HTTP/1.1 401' "$(req $R)"
r=$(req -H "$TK" $R)
check "一覧（アクセスキーあり）に ID とホストだけ" '"id":"t1".*"host":"10.0.2.2"' "$r"
check "一覧に秘密が出ない" '^0$' "$(printf '%s' "$r" | grep -cE 'sec-456|tok-789|hv-5|qv-5|tok-ans')"
check "前の種類（Cloudflare Access・任意のヘッダー）は API キーに移る" '"id":"t1","host":"10.0.2.2","auth":"apikey".*"id":"t4","host":"10.0.2.2","auth":"apikey"' "$r"
check "知らない登録 API は 404 unknown api" '^HTTP/1.1 404.*|"error":"unknown api","api":"nope"' "$(req $R/nope/x)"
check "KeyPort の名前（_ で始まる）で知らないものは 404" '^HTTP/1.1 404' "$(req $R/_nope)"

# ── アプリのキーが無い呼び出しは、どれも断る ──
check "キーの無い読みは 401 key required（前の形の Origin の許可があっても）" '^HTTP/1.1 401.*|"error":"key required"' "$(req -H 'Origin: https://a.example' $R/t1/echo)"
check "Origin の無い、キーの無い読みも 401" '^HTTP/1.1 401' "$(req $R/t1/echo)"
check "本体のアクセスキーだけの書き込み（アプリのキーなし）も 401" '^HTTP/1.1 401.*|"error":"key required"' "$(req -H "$TK" -X PUT --data x $R/t1/w1)"
check "本体のアクセスキーの無い PUT は本体が断る（401）" '^HTTP/1.1 401' "$(req -X PUT --data x $R/t1/w1)"

# ── ペアリング（アプリにキーを渡す） ──
PR=$R/_pair
$ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 2
tap "KeyPort"   # アドオンの画面を開いておく（確認待ちは 1.5 秒ごとに出し直される）
check "知らない登録 API のペアリングは 404 と api" '^HTTP/1.1 404.*|"error":"unknown api","api":"nope"' "$(req "$PR/start?app=X&apis=t1,nope")"
check "使う登録 API（apis）が無いと 400" '^HTTP/1.1 400' "$(req "$PR/start?app=X")"
check "表示名が無いと 400" '^HTTP/1.1 400' "$(req "$PR/start")"
check "ペアリングは GET だけ" '^HTTP/1.1 (401|405)' "$(req -X POST "$PR/start?app=X&apis=t1")"
S=$(body "$PR/start?app=Test%20app&apis=t1")
check "ペアリングの始め：6 桁の番号・32 バイトの札・120 秒" '^[0-9]{6} [A-Za-z0-9_-]{43} 120$' "$(jq -r '"\(.code) \(.ticket) \(.expiresIn)"' <<<"$S")"
TK1=$(jq -r .ticket <<<"$S"); CODE1=$(jq -r .code <<<"$S")
check "許可の前は pending" '"state":"pending"' "$(body $PR/$TK1)"
sleep 2
check "スマホの画面に確認待ち（表示名・番号・登録 API）が出る" "Test app が使おうとしています.*番号 ${CODE1:0:3} ${CODE1:3}.*t1" "$(uitext | tr '\n' ' ')"
$ADB exec-out screencap -p > $SHOTS/keyport-pair-ask.png
tap "許可する"
r=$(body $PR/$TK1)
check "許可したら approved とキーと apis" '"state":"approved","key":"[A-Za-z0-9_-]{43}","apis":\["t1"\]' "$r"
KEY=$(jq -r .key <<<"$r")
check "キーは 1 回だけ（2 回目は expired）" '"state":"expired"' "$(body $PR/$TK1)"
check "知らない札は expired" '"state":"expired"' "$(body $PR/nosuchticket)"
check "キーは記録（logcat）に出ない" '^0$' "$($ADB logcat -d | grep -c -- "$KEY")"
check "保存にキーの平文が無い" '^0$' "$($ADB shell run-as $PKG cat no_backup/addon-secrets/keyport.enc | grep -c -- "$KEY")"
TK2=$(body "$PR/start?app=Spam1&apis=t1" | jq -r .ticket); sleep 2
tap "拒否"
check "断ったら denied" '"state":"denied"' "$(body $PR/$TK2)"
check "断った表示名は 1 分受け付けない（429）" '^HTTP/1.1 429' "$(req "$PR/start?app=Spam1&apis=t1")"

# ── アプリのキーで読む ──
kr() { req -H "X-Relay-Key: $KEY" "$@"; }
r=$(kr "$R/t1/echo/x%20y?a=1&b=2")
check "Cloudflare Access のヘッダーが付く" '"cf-access-client-id":"id-123".*"cf-access-client-secret":"sec-456"' "$r"
check "パスとクエリがつながる" '"path":"/api/echo/x%20y","query":"\?a=1&b=2"' "$r"
check "1 回目は fresh" 'X-Relay-Cache: fresh' "$r"
check "CORS で状態のヘッダーが読める" 'Access-Control-Expose-Headers: (\*|.*X-Relay-Cache)' "$r"
check "アプリのキーは相手に渡さない" '^0$' "$(printf '%s' "$r" | grep -c -- "$KEY")"
check "2 回目はキャッシュ" 'X-Relay-Cache: cached' "$(kr "$R/t1/echo/x%20y?a=1&b=2")"
check "refresh=1 で取り直す（refresh は相手に送らない）" 'X-Relay-Cache: fresh.*|"query":"\?a=1&b=2"' "$(kr "$R/t1/echo/x%20y?a=1&b=2&refresh=1")"
check "キーがあれば Origin を問わず読める" '^HTTP/1.1 200' "$(req -H 'Origin: https://evil.example' -H "X-Relay-Key: $KEY" $R/t1/echo1)"
check "違うキーは 401" '^HTTP/1.1 401' "$(req -H 'X-Relay-Key: wrong' $R/t1/echo1)"
check "許可していない登録 API はキーがあっても 403 not allowed と api" '^HTTP/1.1 403.*|"error":"not allowed","api":"t2"' "$(kr $R/t2/echo)"
check "パスの .. は断る" '^HTTP/1.1 400' "$(kr --path-as-is $R/t1/../t2/echo)"
r=$(req "$R/t1/echo6?a=1&_key=$KEY")
check "?_key= のキーで読める" '^HTTP/1.1 200' "$r"
check "_key は相手に送らない" '"query":"\?a=1"' "$r"
check "/_apis はキーが要る（401 key required）" '^HTTP/1.1 401.*|"error":"key required"' "$(req $R/_apis)"
check "/_apis に許可した登録 API だけが出る" '^\[\{"name":"t1","label":"t1","methods":\["GET","POST","PUT","DELETE"\]\}\]$' "$(body -H "X-Relay-Key: $KEY" $R/_apis)"

# ── アプリのキーで書く（GET に _method と _body） ──
W=$(b64u '{"a":"あ"}')
kw() { req -H "X-Relay-Key: $KEY" "$@"; }
check "キー無しの書き込みは 401" '^HTTP/1.1 401.*|"error":"key required"' "$(req "$R/t1/w1?_method=PUT&_body=$W")"
r=$(kw -H 'Accept: application/vnd.github+json' -H 'X-GitHub-Api-Version: 2022-11-28' "$R/t1/w1?_method=PUT&_body=$W")
check "_method=PUT：相手に PUT で届く" '"method":"PUT"' "$r"
check "_method=PUT：本文がそのまま届く" '"body":"\{\\"a\\":\\"あ\\"\}"' "$r"
check "_method=PUT：Content-Type: application/json で届く" '"content-type":"application/json"' "$r"
check "Accept が渡る" '"accept":"application/vnd.github\+json"' "$r"
check "X-GitHub- のヘッダーが渡る" '"x-github-api-version":"2022-11-28"' "$r"
check "書き込みにも登録 API の認証が付く" '"cf-access-client-secret":"sec-456"' "$r"
check "_method と _body は相手に送らない" '"query":""' "$r"
check "書き込みはキャッシュしない（X-Relay-Cache: none）" 'X-Relay-Cache: none' "$r"
n1=$(printf '%s' "$r" | grep -o '"count":[0-9]*'); n2=$(kw "$R/t1/w1?_method=PUT&_body=$W" | grep -o '"count":[0-9]*')
check "同じ書き込みを 2 回送ると 2 回とも届く" '^届いた$' "$([ -n "$n1" ] && [ "$n1" != "$n2" ] && echo 届いた)"
check "_method=POST は POST で届く" '"method":"POST"' "$(kw "$R/t1/w2?_method=post&_body=$W")"
check "_method=DELETE は DELETE で届く" '"method":"DELETE"' "$(kw "$R/t1/w3?_method=DELETE&_body=$W")"
check "使える方法に無い _method=PATCH は 405" '^HTTP/1.1 405' "$(kw "$R/t1/w3?_method=PATCH&_body=$W")"
check "_method=GET は 405" '^HTTP/1.1 405' "$(kw "$R/t1/w3?_method=GET")"
check "本文の base64url が壊れていると 400" '^HTTP/1.1 400' "$(kw "$R/t1/w3?_method=PUT&_body=%25%25%25")"
r=$(kw "$R/t1/conflict?_method=PUT&_body=$W")
check "相手の 409 をそのまま返す" '^HTTP/1.1 409' "$r"
check "相手の 409 の本文をそのまま返す" '"message":"sha does not match"' "$r"
kw "$R/t1/echo4" >/dev/null
check "書く前：同じ GET はキャッシュ" 'X-Relay-Cache: cached' "$(kw "$R/t1/echo4")"
kw "$R/t1/echo4?_method=PUT&_body=$W" >/dev/null
check "書けたら同じ登録 API のキャッシュを捨てる" 'X-Relay-Cache: fresh' "$(kw "$R/t1/echo4")"
BIG=$(head -c 4600 /dev/urandom | base64 -w0 | tr '+/' '-_' | tr -d '=')
check "本文が大きすぎると 414 too long" '^HTTP/1.1 414.*|"error":"too long"' "$(kw "$R/t1/w4?_method=PUT&_body=$BIG")"
check "GitHub の contents API ほどの本文は通る" '^HTTP/1.1 200' \
  "$(kw "$R/t1/w5?_method=PUT&_body=$(b64u "{\"message\":\"x\",\"content\":\"$(head -c 1200 /dev/urandom | base64 -w0)\",\"sha\":\"$(printf %040d 0)\"}")")"
check "本体のアクセスキーとアプリのキーがそろった PUT は届く" '"method":"PUT"' "$(req -H "$TK" -H "X-Relay-Key: $KEY" -X PUT -H 'Content-Type: application/json' --data '{}' $R/t1/w6)"

# ── 同じアプリが使う登録 API を足す（許可は前のものに足し、キーは新しくなる） ──
S=$(body "$PR/start?app=Test%20app&apis=answer,t2,t3,t4,t5,t6,t7,q1,q2,m1,m2,m3"); TK3=$(jq -r .ticket <<<"$S"); waitui "使おうとしています"
check "足すときの確認待ちに登録 API の表示名が出る" "Test app が使おうとしています.*答えを書き込む" "$(uitext | tr '\n' ' ')"
tap "許可する"
r=$(body $PR/$TK3)
check "足したら apis は前のものと合わせて返る" '"state":"approved","key":"[A-Za-z0-9_-]{43}","apis":\["t1","answer",' "$r"
OLDKEY=$KEY; KEY=$(jq -r .key <<<"$r")
check "足したあと、前のキーは使えない（401）" '^HTTP/1.1 401' "$(req -H "X-Relay-Key: $OLDKEY" $R/_apis)"
check "/_apis に表示名と使える方法が出る" '\{"name":"answer","label":"答えを書き込む","methods":\["GET","PATCH"\]\}' "$(body -H "X-Relay-Key: $KEY" $R/_apis)"

check "Bearer トークン" '"authorization":"Bearer tok-789"' "$(kr $R/t2/echo)"
check "Basic 認証" '"authorization":"Basic dXNlcjpwYXNz"' "$(kr $R/t3/echo)"
check "任意のヘッダー（API キーに移った）" '"x-api-key":"abc"' "$(kr $R/t4/echo)"
r=$(kr "$R/t5/echo?a=1")
check "API キー：ヘッダーに入れる" '"x-extra":"hv-5"' "$r"
check "API キー：クエリに入れる（呼び出し元のクエリの後ろ）" '"query":"\?a=1&appid=qv-5"' "$r"
r=$(kr -H 'X-Trace-Id: tr-1' -H 'X-Other: no' -H 'Accept: application/vnd.test' -H 'Authorization: Bearer evil' "$R/t6/echo")
check "付けるヘッダーが毎回付く" '"notion-version":"2026-03-11"' "$r"
check "アプリから渡すヘッダー（X-Trace-*）は渡る" '"x-trace-id":"tr-1"' "$r"
check "一覧に無いヘッダーは渡らない（X-Other・Accept）" '^0$' "$(printf '%s' "$r" | grep -cE '"x-other"|vnd.test')"
check "アプリの Authorization は渡らず、登録 API の認証が付く" '"authorization":"Bearer tok-6"' "$r"
r=$(kr "$R/t7/hdrs")
check "アプリに返すヘッダー（ETag）" '^ETag: "v1"' "$r"
check "アプリに返すヘッダー（X-Upstream-* の頭が同じもの）" '^X-Upstream-A: a' "$r"
check "一覧に無い応答のヘッダーは返さない（X-Other・Set-Cookie）" '^0$' "$(printf '%s' "$r" | grep -ciE '^(x-other|set-cookie):')"
check "読み込みを待つ時間（1 秒）を過ぎると 502" '^HTTP/1.1 502' "$(kr "$R/t7/slow")"
check "応答の大きさの上限（1 MB）を超えると 502" '"error":"upstream failed"' "$(kr "$R/t7/mid")"
check "既定の上限（5 MB）なら 1.5 MB は通る" '^HTTP/1.1 200' "$(kr "$R/t3/mid")"
check "相手の 500 で前の中身なしは 502" '^HTTP/1.1 502.*|"status":500' "$(kr $R/t4/fail)"
check "相手の 302 は追わずに失敗" '"error":"upstream failed","detail":"upstream 302"' "$(kr $R/t4/redirect)"
check "5 MB を超える応答は断る" '^HTTP/1.1 502' "$(kr $R/t4/big)"
check "取り直し（refresh=1）は相手の 404 をそのまま返す" '^HTTP/1.1 404' "$(kw "$R/t1/missing?refresh=1")"
check "ふつうの GET の相手の 404 は 502" '^HTTP/1.1 502' "$(kw "$R/t1/missing")"
r=$(kr "$R/answer/a1?_method=PATCH&_type=text/plain&_body=$(b64u hello)")
check "_method=PATCH（使える方法にある）は PATCH で届く" '"method":"PATCH"' "$r"
check "_type で本文の Content-Type を変えられる" '"content-type":"text/plain"' "$r"
check "使える方法に無い _method=PUT は 405 method not allowed" '^HTTP/1.1 405.*|"error":"method not allowed","api":"answer"' "$(kr "$R/answer/a1?_method=PUT&_body=$W")"
check "mTLS：証明書と CA ありで通る" '"clientCert":\{[^}]*"CN":"keyport-test-client"' "$(kr $R/m1/echo)"
check "mTLS：証明書なしは失敗" '^HTTP/1.1 502' "$(kr $R/m2/echo)"
check "mTLS：CA なし（信頼できないサーバー）は失敗" '^HTTP/1.1 502' "$(kr $R/m3/echo)"

# ── 失敗の文に、URL のクエリの API キーが出ない ──
$ADB logcat -c
r1=$(kr "$R/q1/echo?x=1")
r2=$(kr "$R/q2/slow?x=1")
check "つながらない相手は 502（クエリの API キーの登録 API）" '^HTTP/1.1 502' "$r1"
check "読み込みが切れた相手は 502（クエリの API キーの登録 API）" '^HTTP/1.1 502' "$r2"
echo "     （参考）つながらないときの detail：$(printf '%s' "$r1" | grep -o '"detail":"[^"]*"')"
echo "     （参考）読み込みが切れたときの detail：$(printf '%s' "$r2" | grep -o '"detail":"[^"]*"')"
check "応答（本文とヘッダー）にクエリの API キーが出ない" '^0$' "$(printf '%s\n%s' "$r1" "$r2" | grep -cE 'qv-secret-123|qv-secret-456')"
check "記録（logcat）にクエリの API キーが出ない" '^0$' "$($ADB logcat -d | grep -cE 'qv-secret-123|qv-secret-456')"
$ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 1
tap "KeyPort"
# 失敗した札（登録 API の面）が見えるまで下へ
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do uitext | grep -q "^失敗しました$" && break; $ADB shell input swipe 500 1500 500 900 300; sleep 1; done
U=$(uitext | tr '\n' ' ')
check "画面の登録 API に、失敗した札が出る" '失敗しました' "$U"
check "失敗した登録 API の行に、失敗の理由（短い頭）が出る" '最後の結果：[^ （]' "$U"
check "一覧の失敗の理由に、相手の英語の文や括弧の細かい理由が出ない" '^0$' "$(printf '%s' "$U" | grep -cE '最後の結果：[^ ]*（|最後の結果：失敗')"
check "画面にクエリの API キーが出ない" '^0$' "$(printf '%s' "$U" | grep -cE 'qv-secret-123|qv-secret-456')"
$ADB exec-out screencap -p > $SHOTS/keyport-list.png

# ── 相手が止まったとき ──
kr "$R/t4/echo2" >/dev/null   # キャッシュを作る（t4 はキャッシュの秒数が 0 なので、次は取りに行く）
pkill -f "$T/server.cjs"; sleep 0.5
check "相手が止まっても前の中身を返す（stale）" 'X-Relay-Cache: stale' "$(kr "$R/t4/echo2")"
check "取り直し（refresh=1）は相手が止まると 502 upstream failed" '^HTTP/1.1 502.*|"error":"upstream failed"' "$(kr "$R/t4/echo2?refresh=1")"
check "相手が止まったときの書き込みは 502 upstream failed" '"error":"upstream failed"' "$(kr "$R/t1/echo2?_method=PUT&_body=$W")"
node $T/server.cjs > $WD/server.log 2>&1 & sleep 1

# ── 確認待ちの数の上限と期限 ──
TA=$(body "$PR/start?app=AppA&apis=t1" | jq -r .ticket); T0=$(date +%s)
body "$PR/start?app=AppB&apis=t1" >/dev/null; body "$PR/start?app=AppC&apis=t1" >/dev/null
check "確認待ちは同時に 3 件まで（4 件目は 429）" '^HTTP/1.1 429' "$(req "$PR/start?app=AppD&apis=t1")"

# ── つないだアプリの面と、接続の解除 ──
$ADB shell am start -n $PKG/.MainActivity >/dev/null; sleep 1
tap "KeyPort"
# 「つないだアプリ」の面の［接続を解除］が見えるまで下へ
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do uitext | grep -q "^接続を解除$" && break; $ADB shell input swipe 500 1500 500 900 300; sleep 1; done
check "つないだアプリの面に、アプリと登録 API と最後に使った時刻が出る" 'Test app.*t1、答えを書き込む.*最後に使った：' "$(uitext | tr '\n' ' ')"
$ADB exec-out screencap -p > $SHOTS/keyport-apps.png
tap "接続を解除"   # 行の右のボタン
tap "接続を解除"   # 確かめの文のボタン
check "接続を解除したら、そのキーは 401" '^HTTP/1.1 401' "$(kr "$R/t1/echo8")"

left=$((T0 + 110 - $(date +%s))); [ $left -gt 0 ] && { echo "     （2 分近くまで待つ：あと $left 秒）"; sleep $left; }
check "2 分の前（110 秒）はまだ pending" '"state":"pending"' "$(body $PR/$TA)"
until body $PR/$TA | grep -q expired || [ $(($(date +%s) - T0)) -gt 160 ]; do sleep 1; done
el=$(($(date +%s) - T0))
check "確認待ちは 2 分で expired（$el 秒で切れた）" '^ok$' "$([ $el -ge 115 ] && [ $el -le 130 ] && echo ok)"
check "切れたら新しく始められる（3 件の枠があく）" '^HTTP/1.1 200' "$(req "$PR/start?app=AppD&apis=t1")"
check "断った表示名も 1 分を過ぎたら受け付ける" '^HTTP/1.1 200' "$(req "$PR/start?app=Spam1&apis=t1")"

# ── 保存の暗号化と、落ちていないこと ──
check "保存に秘密の平文が無い" '^0$' "$($ADB shell run-as $PKG cat no_backup/addon-secrets/keyport.enc | grep -cE 'sec-456|tok-789|qv-secret|BEGIN CERTIFICATE')"
check "本体が落ちていない" '^0$' "$($ADB logcat -d -s AndroidRuntime:E | grep -c FATAL)"
echo "== 結果：PASS $pass / FAIL $fail"
pkill -f "$T/server.cjs"
$ADB forward --remove tcp:$HP >/dev/null 2>&1
[ $fail -eq 0 ]
