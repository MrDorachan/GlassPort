#!/usr/bin/env bash
# エミュレーターの Chrome で、TapePort の長い録音を <audio>（crossOrigin。WebAudio に通すときと同じ形）で再生・シークする試験。
# 先に scripts/addon-test/tapeport.sh を流す（長い録音を作り、その id を /tmp/tapeport-long-id に書く）。
#   bash scripts/addon-test/tapeport-chrome/run.sh
# ページは http://localhost:8090/（Even アプリの中のプラグインアプリと同じ形の Origin）から開く。
# 再生して 4 秒で 3 秒以上進む、最後の近くと真ん中にシークしてそこから進む、誤りが無い、を確かめる。最後に「NG 0 件」と出れば合格。
set -u
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
ADB=$ANDROID_HOME/platform-tools/adb
cd "$(dirname "$0")"
case "$($ADB get-serialno | tr -d '\r')" in emulator-*) ;; *) echo "エミュレーターだけで動かします"; exit 1 ;; esac
ID=$(cat /tmp/tapeport-long-id)
python3 -m http.server 8090 --bind 127.0.0.1 >/dev/null 2>&1 & SRV=$!
trap 'kill $SRV 2>/dev/null' EXIT
$ADB reverse tcp:8090 tcp:8090 >/dev/null
$ADB forward tcp:9222 localabstract:chrome_devtools_remote >/dev/null
$ADB shell am start -a android.intent.action.VIEW -d http://localhost:8090/audio.html com.android.chrome >/dev/null
sleep 6
R=$(timeout 90 node cdp-audio.mjs "$ID")
echo "$R"
python3 - "$R" <<'EOF'
import json, sys
d = json.loads(sys.argv[1].strip().splitlines()[0])
ng = 0
def check(name, ok):
    global ng
    print(("  OK  " if ok else "  NG  ") + name)
    ng += 0 if ok else 1
check(f"長さが 395〜405 秒（{d['dur']}）", 395 <= d["dur"] <= 405)
check(f"再生して進む（{d['t1']}）", d["t1"] >= 3)
check(f"最後の近くにシークして進む（{d['t2']}）", d["t2"] >= d["dur"] - 8 + 3 or d["t2"] >= d["dur"] - 1)
check(f"真ん中にシークして進む（{d['t3']}）", 202 <= d["t3"] <= 206)
check(f"誤りが無い（{d['log']}）", not d["log"])
print(f"\nNG {ng} 件")
sys.exit(ng)
EOF
