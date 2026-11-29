#!/usr/bin/env bash
# 画面の試し用：届いた録音が 2 件ある PC ブリッジを、一時フォルダとポート 18790・18791 で起動する（ffmpeg が要る）。
#   bash test/ui-fixture.sh        → http://127.0.0.1:18790/#tapeport を開いて試す。止めるのは node pc-bridge.mjs stop（同じ環境変数で）か Ctrl+C
# 録音は ffmpeg で作った 20 秒の音（440Hz）と 3 秒の音。1 件目は 1MB 未満なので、大きさは KB で出る。
set -eu
cd "$(dirname "$0")/.."
T=${FIXTURE_DIR:-$(mktemp -d)}
REC=$T/rec/2026-11-28
mkdir -p "$REC" "$T/data"
ffmpeg -loglevel error -y -f lavfi -i "sine=frequency=440:duration=20" -c:a libopus -b:a 32k "$REC/20261128-101500 test.opus"
ffmpeg -loglevel error -y -f lavfi -i "sine=frequency=660:duration=3" -c:a libopus -b:a 32k "$REC/20261128-111500.opus"
printf '{"name":"test","star":true,"seconds":20,"startedAtMs":1795849500000}' > "$REC/20261128-101500 test.json"
printf '{"seconds":3,"startedAtMs":1795853100000}' > "$REC/20261128-111500.json"
python3 - "$T" "$REC" <<'EOF'
import json, os, sys, hashlib
t, rec = sys.argv[1:]
def entry(name, path):
    b = open(path, 'rb').read()
    return {"device": "d1", "phone": "Test phone", "addon": "tapeport", "name": name, "path": path,
            "size": len(b), "sha256": hashlib.sha256(b).hexdigest(), "at": 1795853200000}
received = [
    entry("20261128-111500.opus", f"{rec}/20261128-111500.opus"),
    entry("20261128-111500.json", f"{rec}/20261128-111500.json"),
    entry("20261128-101500.opus", f"{rec}/20261128-101500 test.opus"),
    entry("20261128-101500.json", f"{rec}/20261128-101500 test.json"),
]
state = {"pcId": "0123456789abcdef", "pcName": "Test PC", "rev": 1, "apis": [], "devices": [], "received": received,
         "autoFetch": True, "recordingsDir": f"{t}/rec"}
json.dump(state, open(f"{t}/data/state.json", "w"))
EOF
echo "fixture: $T"
GLASSPORT_BRIDGE_PLAIN=1 GLASSPORT_BRIDGE_DATA=$T/data GLASSPORT_BRIDGE_UI_PORT=18790 GLASSPORT_BRIDGE_PHONE_PORT=18791 exec node server.mjs
