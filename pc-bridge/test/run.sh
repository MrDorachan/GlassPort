#!/usr/bin/env bash
# PC ブリッジの試験を全部流す（Linux か WSL。Node.js 18 以上と openssl が要る）。
#   bash test/run.sh   → 口の試験（protocol.mjs）・前の保存の移し（migrate.mjs）・起動と停止（launch.mjs）
# 一時フォルダと、ふだんと別のポート（18780・18781、18790・18791）を使う。
set -u
cd "$(dirname "$0")/.."
T=$(mktemp -d)
trap 'kill $P 2>/dev/null; rm -rf "$T"' EXIT
GLASSPORT_BRIDGE_PLAIN=1 GLASSPORT_BRIDGE_POLL_HOLD_MS=1000 GLASSPORT_BRIDGE_TEST=1 \
GLASSPORT_BRIDGE_DATA="$T/data" GLASSPORT_BRIDGE_RECORDINGS="$T/rec" \
GLASSPORT_BRIDGE_UI_PORT=18780 GLASSPORT_BRIDGE_PHONE_PORT=18781 node server.mjs > "$T/server.log" 2>&1 &
P=$!
for i in $(seq 1 40); do curl -s -m 1 http://127.0.0.1:18780/api/pc >/dev/null && break; sleep 0.25; done
ok=0
UI=http://127.0.0.1:18780 PHONE_PORT=18781 node test/protocol.mjs || ok=1
kill $P 2>/dev/null
node test/migrate.mjs || ok=1
node test/launch.mjs || ok=1
exit $ok
