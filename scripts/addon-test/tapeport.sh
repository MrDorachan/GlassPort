#!/usr/bin/env bash
# TapePort のアドオン（id tapeport、/tapeport）の試験。エミュレーターを起動してから
#   bash scripts/addon-test/tapeport.sh
#
# - 入れる前は /tapeport が 404。入れると /status が ready
# - どの口も鍵なしで受ける（own-auth）。GlassPort のアクセスキーも要らない
# - 10 秒の音を録って止めると、一覧に出て、/file が Ogg Opus（Range に 206）。録音中は 409
# - /start の continues と /stop の本文が録音の横の .json に残る
# - /meta の名前（60 文字まで）と ★、/delete（知らない id は 404、録音中は 409）
# - 空きが下限を切ると /audio が 507 で閉じる（stopReason full）。閉じたあとの /audio は 409
# - 強制終了で途中になった録音は、起動し直したときに拾って保存する（stopReason recovered）
# PC 連携（録音を PC に渡す）は、PC ブリッジの試験で確かめる（ここでは扱わない）。
# 最後に「NG 0 件」と出れば合格。
set -u
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
PKG=io.github.mrdorachan.evenhubbackend
ID=tapeport
cd "$(dirname "$0")/../.."
W=$(mktemp -d)

./gradlew --no-daemon -q assembleDebug 2>&1 | grep -v '^$' | grep -v '^w:' | tail -30
$ADB wait-for-device
# 本体のデータを消すので、エミュレーターだけで動かす
case "$($ADB get-serialno | tr -d '\r')" in emulator-*) ;; *) echo "エミュレーターだけで動かします（ANDROID_SERIAL でエミュレーターを選んでください）"; exit 1 ;; esac
$ADB install -r -g app/build/outputs/apk/debug/app-debug.apk | tail -1
TOKEN=0123456789abcdef0123456789abcdef
$ADB shell am force-stop $PKG
$ADB shell pm clear $PKG >/dev/null
echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"bridge_enabled\" value=\"true\" /><boolean name=\"setup_done\" value=\"true\" /><string name=\"token\">$TOKEN</string></map>" \
  | $ADB shell run-as $PKG sh -c "'mkdir -p shared_prefs && cat > shared_prefs/backend_prefs.xml'"
$ADB shell am start -n $PKG/.MainActivity >/dev/null
sleep 3
$ADB forward tcp:8770 tcp:8770 >/dev/null

B=http://127.0.0.1:8770
U=$B/tapeport
NG=0
check() { if printf '%s' "$3" | grep -qE -- "$2"; then echo "  OK  $1"; else echo "  NG  $1（「$2」が無い）：$(printf '%s' "$3" | head -c 300)"; NG=$((NG+1)); fi; }
code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
js() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }
submit() { $ADB shell am start -W -n $PKG/.addon.DebugSubmitActivity --es addon $ID --es action "$1" --es json "b64:$(printf '%s' "${2:-{\}}" | base64 -w0)" >/dev/null; }
waitlog() { for i in $(seq 1 ${2:-30}); do L=$($ADB logcat -d | grep -a "tapeport: $1:" | tail -1); [ -n "$L" ] && { echo "$L"; return; }; sleep 1; done; echo "(timeout)"; }
pcm() { # 秒数ぶんの音（220Hz と 330Hz）を 1 秒ずつのファイルに
  python3 - "$W" "$1" <<'EOF'
import math, struct, sys, random
for i in range(int(sys.argv[2])):
    with open(f"{sys.argv[1]}/pcm{i}.raw", "wb") as f:
        for n in range(16000):
            t = (i * 16000 + n) / 16000
            v = 0.3 * math.sin(2 * math.pi * 220 * t) + 0.2 * math.sin(2 * math.pi * 330 * t) + random.uniform(-0.02, 0.02)
            f.write(struct.pack("<h", int(v * 32767)))
EOF
}
start() { curl -s -X POST -d "${1:-{\"source\":\"glasses\"\}}" $U/start | js 'd["id"]'; }
feed() { for i in $(seq 0 $(($2 - 1))); do curl -s -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$W/pcm$i.raw" "$U/audio?id=$1" >/dev/null; done; }
sidecar() { $ADB shell run-as $PKG sh -c "'cat \$(find files -name $1.json | head -1)'" </dev/null 2>/dev/null; }

echo "== 入れる前 =="
check "/tapeport は 404" "^404$" "$(code $U/status)"

echo "== 入れる =="
R=$(bash scripts/addon-test/push-addon.sh :addons:tapeport addons/tapeport)
check "インストール" "\"ok\":true,\"id\":\"$ID\",\"versionCode\":[0-9]+" "$R"
sleep 1
check "/status が ready" '"ok":true' "$(curl -s $U/status)"
check "/status に ready:true" '"ready":true' "$(curl -s $U/status)"

echo "== 鍵なしで受ける（own-auth） =="
check "/list は鍵なしで 200" "^200$" "$(code $U/list)"
check "/list は空" '"items":\[\]' "$(curl -s $U/list | tr -d ' ')"
check "知らない id の /delete は鍵なしで 404" "^404$" "$(code -X POST "$U/delete?id=20200101-000000")"
check "知らない id の /meta は鍵なしで 404" "^404$" "$(code -X POST -d '{"star":true}' "$U/meta?id=20200101-000000")"

echo "== 呼び出し元（Origin） =="
PT_ORIGIN="http://localhost:38123"
check "Origin なしは 200" "^200$" "$(code $U/list)"
check "Pocket Tape の Origin（http://localhost:<ポート>）は 200" "^200$" "$(code -H "Origin: $PT_ORIGIN" $U/list)"
check "ポートの無い http://localhost も 200" "^200$" "$(code -H "Origin: http://localhost" $U/status)"
# Even アプリはプラグインアプリを、起動のたびに違うポート番号で開く。ポート番号は見ない
for h in 127.0.0.1 localhost; do
  for port in ":39789" ":8092" ":65535" ""; do
    check "Origin http://$h$port の /list は 200" "^200$" "$(code -H "Origin: http://$h$port" $U/list)"
  done
done
for o in https://example.com http://127.0.0.2:8090 http://localhost.example.com http://127.0.0.1.example.com null https://localhost:443 https://127.0.0.1:443; do
  check "Origin $o の /list は 403" "^403$" "$(code -H "Origin: $o" $U/list)"
done
O1=$(start "{\"source\":\"glasses\"}")
pcm 10
feed "$O1" 2
curl -s -X POST -d '{}' "$U/stop?id=$O1" >/dev/null
check "ほかの Origin の /file は 403" "^403$" "$(code -H 'Origin: https://example.com' "$U/file?id=$O1")"
check "ほかの Origin の /delete は 403" "^403$" "$(code -X POST -H 'Origin: https://example.com' "$U/delete?id=$O1")"
check "ほかの Origin の /meta は 403" "^403$" "$(code -X POST -H 'Origin: https://example.com' -d '{"star":true}' "$U/meta?id=$O1")"
check "断ったあとも録音は残っている" "\"id\":\"$O1\"" "$(curl -s $U/list | tr -d ' ')"
O2=$(start)
feed "$O2" 1
check "録音中にほかの Origin の /start は 403" "^403$" "$(code -X POST -H 'Origin: https://example.com' -d '{}' $U/start)"
check "ほかの Origin の /stop は 403" "^403$" "$(code -X POST -H 'Origin: https://example.com' -d '{}' "$U/stop?id=$O2")"
check "ほかの Origin の /audio は 403" "^403$" "$(code -X POST -H 'Origin: https://example.com' -H 'Content-Type: application/octet-stream' --data-binary @"$W/pcm0.raw" "$U/audio?id=$O2")"
check "録音は止まっていない" '"recording":true' "$(curl -s $U/status)"
check "Pocket Tape の Origin で止められる" '"ok":true' "$(curl -s -X POST -H "Origin: $PT_ORIGIN" -d '{}' "$U/stop?id=$O2")"
check "Host: evil.example:8770 の /list（Origin なし）は 403" "^403$" "$(code -H 'Host: evil.example:8770' $U/list)"
check "Host: evil.example:8770 の /file（Origin なし）は 403" "^403$" "$(code -H 'Host: evil.example:8770' "$U/file?id=$O1")"
check "Host: evil.example の /delete は 403" "^403$" "$(code -X POST -H 'Host: evil.example' "$U/delete?id=$O1")"
check "Host: 127.0.0.1:8770 は 200" "^200$" "$(code -H 'Host: 127.0.0.1:8770' $U/list)"
check "Host: localhost:8770 は 200" "^200$" "$(code -H 'Host: localhost:8770' $U/list)"
check "Host: [::1]:8770 は 200" "^200$" "$(code -H 'Host: [::1]:8770' $U/list)"
check "Host の無い要求（HTTP/1.0）は 403" "^403$" "$(code -0 -H 'Host:' $U/list)"
for v in cross-site same-origin same-site none; do
  check "Origin なし＋Sec-Fetch-Site: $v の /file は 403" "^403$" "$(code -H "Sec-Fetch-Site: $v" -H 'Sec-Fetch-Mode: no-cors' -H 'Range: bytes=0-' "$U/file?id=$O1")"
  check "Origin なし＋Sec-Fetch-Site: $v の /list は 403" "^403$" "$(code -H "Sec-Fetch-Site: $v" $U/list)"
done
check "Sec-Fetch-* なしは 200（このスマホのアプリ）" "^200$" "$(code $U/list)"
check "Pocket Tape の Origin＋Sec-Fetch-Site: cross-site（cors）は 206" "^206$" "$(code -H "Origin: $PT_ORIGIN" -H 'Sec-Fetch-Site: cross-site' -H 'Sec-Fetch-Mode: cors' -H 'Range: bytes=0-' "$U/file?id=$O1")"
check "断ったあとも録音は残っている（Host）" "\"id\":\"$O1\"" "$(curl -s $U/list | tr -d ' ')"
curl -s -X POST "$U/delete?id=$O1" >/dev/null; curl -s -X POST "$U/delete?id=$O2" >/dev/null

echo "== 10 秒録って止める =="
pcm 10
ID1=$(start '{"source":"glasses","clientStartedAt":1}')
check "/start が id を返す" '^[0-9]{8}-[0-9]{6}$' "$ID1"
feed "$ID1" 3
check "/status が録音中" '"recording":true' "$(curl -s $U/status)"
check "録音中の /file は 409" "^409$" "$(code "$U/file?id=$ID1")"
check "録音中の /delete は 409" "^409$" "$(code -X POST "$U/delete?id=$ID1")"
I=3; while [ $I -lt 10 ]; do curl -s -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$W/pcm$I.raw" "$U/audio?id=$ID1" >/dev/null; I=$((I+1)); done
S=$(curl -s -X POST -d '{"gaps":0,"chunks":200}' "$U/stop?id=$ID1")
check "/stop が保存の結果を返す" '"ok":true' "$S"
check "長さ 10 秒前後" '^yes$' "$(printf '%s' "$S" | js '"yes" if 9.5 <= d.get("seconds",0) <= 10.5 else "no "+str(d.get("seconds"))')"
check "/status が止まっている" '"recording":false' "$(curl -s $U/status)"
L=$(curl -s $U/list | tr -d ' ')
check "/list に出る（waiting）" "\"id\":\"$ID1\"[^}]*\"state\":\"waiting\"" "$L"

echo "== /file =="
curl -s -D $W/file.h -o $W/file.opus "$U/file?id=$ID1"
check "200 と audio/ogg" "^HTTP/1.1 200.*[Cc]ontent-[Tt]ype: audio/ogg" "$(tr -d '\r' < $W/file.h | tr '\n' ' ')"
check "Ogg Opus（OggS と OpusHead）" "^yes$" "$(head -c 64 $W/file.opus | grep -qa OpusHead && head -c 4 $W/file.opus | grep -qa OggS && echo yes || echo no)"
if command -v ffprobe >/dev/null; then
  D=$(ffprobe -v error -show_entries format=duration -of csv=p=0 $W/file.opus 2>/dev/null || echo 0)
  check "ffprobe で 9.5〜10.5 秒（$D）" "^yes$" "$(python3 -c "print('yes' if 9.5 <= float('${D:-0}') <= 10.5 else 'no')")"
fi
curl -s -D $W/range.h -o $W/range.bin -H 'Range: bytes=0-99' "$U/file?id=$ID1"
check "Range は 206 と Content-Range" "^HTTP/1.1 206.*[Cc]ontent-[Rr]ange: bytes 0-99/[0-9]+" "$(tr -d '\r' < $W/range.h | tr '\n' ' ')"
check "Range の 100 バイトが頭と同じ" "^yes$" "$([ "$(head -c 100 $W/file.opus | sha256sum)" = "$(sha256sum < $W/range.bin)" ] && echo yes || echo no)"
check "知らない id は 404" "^404$" "$(code "$U/file?id=20200101-000000")"
check "桁あふれの Range は 416" "^416$" "$(code -H 'Range: bytes=99999999999999999999-' "$U/file?id=$ID1")"
check "桁あふれの末尾の Range は 416" "^416$" "$(code -H 'Range: bytes=-99999999999999999999' "$U/file?id=$ID1")"
check "そのあともアドオンが動いている" '"ready":true' "$(curl -s $U/status)"

echo "== continues と /stop の本文が .json に残る =="
ID2=$(start "{\"source\":\"glasses\",\"continues\":\"$ID1\"}")
feed "$ID2" 2
curl -s -X POST -d '{"gaps":3,"endedBy":"user"}' "$U/stop?id=$ID2" >/dev/null
J2=$(sidecar "$ID2")
check ".json に continues" "\"continues\":\"$ID1\"" "$(printf '%s' "$J2" | tr -d ' ')"
check ".json の client に /stop の本文" '"gaps":3' "$(printf '%s' "$J2" | tr -d ' ')"
ID3=$(start '{"continues":"../x"}'); feed "$ID3" 1; curl -s -X POST -d '{}' "$U/stop?id=$ID3" >/dev/null
check "形の違う continues は残さない" "^yes$" "$(sidecar "$ID3" | grep -q continues && echo no || echo yes)"

echo "== /stop の本文の大きさの上限 =="
ID6=$(start); feed "$ID6" 1
python3 -c "import json; print(json.dumps({'x': 'a' * 20000}))" > $W/big.json
check "16KB を超える本文の /stop は 413" "^413$" "$(code -X POST --data-binary @$W/big.json "$U/stop?id=$ID6")"
check "ふつうの本文なら止められる" '"ok":true' "$(curl -s -X POST -d '{}' "$U/stop?id=$ID6")"

echo "== 長い録音（1MB を超える）：Range で 1MB ずつ最後まで読める =="
ID7=$(start)
for k in $(seq 1 40); do feed "$ID7" 10; done # 400 秒（約 1.2MB）
curl -s -X POST -d '{}' "$U/stop?id=$ID7" >/dev/null
SIZE7=$(curl -s $U/list | js '[i for i in d["items"] if i["id"]=="'$ID7'"][0]["bytes"]')
check "1MB を超える（$SIZE7 バイト）" "^yes$" "$([ "${SIZE7:-0}" -gt 1048576 ] && echo yes || echo no)"
curl -s -D $W/r0.h -o $W/r0.bin -H 'Range: bytes=0-' "$U/file?id=$ID7"
check "bytes=0- は 1MB までの 206" "^HTTP/1.1 206.*[Cc]ontent-[Rr]ange: bytes 0-1048575/$SIZE7" "$(tr -d '\r' < $W/r0.h | tr '\n' ' ')"
: > $W/joined.opus; FROM=0; N=0
while [ $FROM -lt ${SIZE7:-0} ] && [ $N -lt 20 ]; do
  curl -s -o $W/part.bin -H "Range: bytes=$FROM-" "$U/file?id=$ID7"; cat $W/part.bin >> $W/joined.opus
  FROM=$(stat -c %s $W/joined.opus); N=$((N+1))
done
curl -s -o $W/whole.opus "$U/file?id=$ID7"
check "1MB ずつつないだ物が丸ごとと同じ（$N 回）" "^yes$" "$([ "$(sha256sum < $W/joined.opus)" = "$(sha256sum < $W/whole.opus)" ] && echo yes || echo no)"
if command -v ffprobe >/dev/null; then
  D7=$(ffprobe -v error -show_entries format=duration -of csv=p=0 $W/joined.opus 2>/dev/null || echo 0)
  check "ffprobe で 395〜405 秒（$D7）" "^yes$" "$(python3 -c "print('yes' if 395 <= float('${D7:-0}') <= 405 else 'no')")"
  E7=$(ffmpeg -v error -i $W/joined.opus -f null - 2>&1 | head -3)
  check "ffmpeg で最後まで読めて誤りが無い" "^ok$" "${E7:-ok}"
fi
echo "     長い録音の id：$ID7（Chrome の audio の試験に使う）"
echo "$ID7" > /tmp/tapeport-long-id

echo "== 名前と ★（/meta） =="
check "61 文字の名前は 400" "^400$" "$(code -X POST -d "{\"name\":\"$(printf 'あ%.0s' $(seq 1 61))\"}" "$U/meta?id=$ID1")"
check "star が真偽でなければ 400" "^400$" "$(code -X POST -d '{"star":"yes"}' "$U/meta?id=$ID1")"
check "60 文字の名前と ★ を付けられる" '"ok":true' "$(curl -s -X POST -d "{\"name\":\"$(printf 'い%.0s' $(seq 1 60))\",\"star\":true}" "$U/meta?id=$ID1")"
check "名前と ★ を変えられる" '"ok":true' "$(curl -s -X POST -d '{"name":"打ち合わせ","star":true}' "$U/meta?id=$ID1")"
check "/list に名前と ★" "\"id\":\"$ID1\"[^}]*\"name\":\"打ち合わせ\",\"star\":true" "$(curl -s $U/list | tr -d ' ')"
check "空の名前で名前を消せる" '"ok":true' "$(curl -s -X POST -d '{"name":""}' "$U/meta?id=$ID1")"
check "/list から名前が消える" "^yes$" "$(curl -s $U/list | js '"yes" if not [i for i in d["items"] if i["id"]=="'$ID1'"][0].get("name") else "no"')"

echo "== 削除 =="
check "/delete" '"ok":true' "$(curl -s -X POST "$U/delete?id=$ID3")"
check "/list から消える" "^yes$" "$(curl -s $U/list | grep -q "$ID3" && echo no || echo yes)"
check "消した id の /file は 404" "^404$" "$(code "$U/file?id=$ID3")"

echo "== 空きが下限を切ると 507 で閉じる =="
$ADB logcat -c
submit test-min-free '{"bytes":1000000000000000}'
check "空きの下限を変える（試験だけ）" 'test-min-free: ok' "$(waitlog test-min-free 10)"
ID4=$(start)
check "/audio が 507" "^507$" "$(curl -s -o $W/full.json -w '%{http_code}' -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$W/pcm0.raw" "$U/audio?id=$ID4")"
check "507 の本文に full" '"error":"full"' "$(cat $W/full.json)"
check "閉じたので次の /audio は 409" "^409$" "$(code -X POST -H 'Content-Type: application/octet-stream' --data-binary @"$W/pcm0.raw" "$U/audio?id=$ID4")"
check ".json の stopReason が full" '"stopReason":"full"' "$(sidecar "$ID4" | tr -d ' ')"
$ADB logcat -c
submit test-min-free '{"bytes":0}'
waitlog test-min-free 10 >/dev/null

echo "== 強制終了のあとに拾う =="
ID5=$(start)
feed "$ID5" 4
sleep 2
# 本体を強制終了する（force-stop は使わない：Android 15 は止めたアプリを次に開くときに起動の知らせ（BOOT_COMPLETED）を送り、本体がそこで落ちるため）
PID=$($ADB shell pidof $PKG | tr -d '\r')
$ADB shell "run-as $PKG kill -9 $PID" 2>/dev/null || $ADB shell am force-stop $PKG
$ADB shell am start -n $PKG/.MainActivity >/dev/null
# 起動を待つ（本体が起動の知らせ（BOOT_COMPLETED）の受け口で落ちることがあるので、30 秒で上がらなければ開き直す）
for k in 1 2; do
  for i in $(seq 1 30); do [ "$(code $U/status)" = 200 ] && break 2; sleep 1; done
  $ADB shell am start -n $PKG/.MainActivity >/dev/null
done
L5=$(curl -s $U/list | tr -d ' ')
check "起動し直すと一覧に出る" "\"id\":\"$ID5\"" "$L5"
J5=$(sidecar "$ID5" | tr -d ' ')
check ".json の stopReason が recovered" '"stopReason":"recovered"' "$J5"
check "/file が読める" "^200$" "$(code "$U/file?id=$ID5")"

echo
echo "NG $NG 件"
rm -rf "$W"
exit $NG
