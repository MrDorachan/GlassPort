#!/usr/bin/env bash
# GlassPort PC ブリッジの Windows 向けの zip を作る（WSL で動かす。Windows の .NET Framework の csc.exe を使う）。
#   bash scripts/release/build-bridge-zip.sh
#     → build/release/pc-bridge-<バージョン>/GlassPort-PC-Bridge-<バージョン>-windows.zip と、その SHA-256 と大きさ
#   Releases には、タグ pc-bridge-v<バージョン> で上げる。
#
# 中身：GlassPort PC Bridge.exe（窓を出さない起動用のファイル）、pc-bridge.cmd（コマンド）、app\（ブリッジ本体）、
#       node\（nodejs.org の公式の Node.js、win-x64。node.exe と LICENSE）、README・LICENSE・CHANGELOG。
#
# 変えられること（環境変数）：
#   NODE_VERSION  同梱する Node.js の版（既定は nodejs.org の dist/index.json でいちばん新しい LTS）
#   NODE_CACHE    取ってきた Node.js を置くフォルダ（既定 build/node-cache。その下の node-win-x64-<版>）
#   OUT_DIR       zip の出力先（既定 build/release/pc-bridge-<バージョン>）
#   CSC           csc.exe の場所（既定 /mnt/c/Windows/Microsoft.NET/Framework64/v4.0.30319/csc.exe）
set -euo pipefail
cd "$(dirname "$0")/../.."
ROOT=$(pwd)

VER=$(python3 -c 'import json;print(json.load(open("pc-bridge/package.json"))["version"])')
NODE_CACHE=${NODE_CACHE:-$ROOT/build/node-cache}
OUT_DIR=${OUT_DIR:-$ROOT/build/release/pc-bridge-$VER}
CSC=${CSC:-/mnt/c/Windows/Microsoft.NET/Framework64/v4.0.30319/csc.exe}

if [ -z "${NODE_VERSION:-}" ]; then
  NODE_VERSION=$(curl -fsSL https://nodejs.org/dist/index.json | python3 -c 'import json,sys
print(next(x["version"] for x in json.load(sys.stdin) if x["lts"] and "win-x64-zip" in x["files"]))')
fi
NODE_DIR="$NODE_CACHE/node-win-x64-$NODE_VERSION"

# 1. Node.js：公式の zip を SHASUMS256.txt と照らしてから展開する（一度取れば次からはそれを使う）
if [ ! -f "$NODE_DIR/node.exe" ]; then
  TMP=$(mktemp -d)
  NZ="node-$NODE_VERSION-win-x64.zip"
  curl -fsSL -o "$TMP/$NZ" "https://nodejs.org/dist/$NODE_VERSION/$NZ"
  curl -fsSL -o "$TMP/SHASUMS256.txt" "https://nodejs.org/dist/$NODE_VERSION/SHASUMS256.txt"
  (cd "$TMP" && grep " $NZ\$" SHASUMS256.txt | sha256sum -c -) || { echo "Node.js の zip の SHA-256 が合いません"; exit 1; }
  python3 -c 'import sys,zipfile; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])' "$TMP/$NZ" "$TMP/x"
  mkdir -p "$NODE_CACHE"
  mv "$TMP/x/node-$NODE_VERSION-win-x64" "$NODE_DIR"
  cp "$TMP/SHASUMS256.txt" "$NODE_DIR/SHASUMS256.txt"
  rm -rf "$TMP"
fi

# 2. 試験（Linux の Node で。PLAIN の保存で動かす）
source ~/.nvm/nvm.sh >/dev/null 2>&1 || true
bash pc-bridge/test/run.sh >/dev/null || { echo "試験が通りません（bash pc-bridge/test/run.sh）"; exit 1; }

# 3. 並べる
NAME="GlassPort-PC-Bridge-$VER-windows"
STAGE=$(mktemp -d)
D="$STAGE/$NAME"
mkdir -p "$D/app" "$D/node"
for f in server.mjs pc-bridge.mjs ui.html package.json; do cp "pc-bridge/$f" "$D/app/"; done
for f in README.md README.ja.md LICENSE CHANGELOG.md; do cp "pc-bridge/$f" "$D/"; done
cp "$NODE_DIR/node.exe" "$D/node/node.exe"
cp "$NODE_DIR/LICENSE" "$D/node/LICENSE"
printf '@"%%~dp0node\\node.exe" "%%~dp0app\\pc-bridge.mjs" %%*\r\n' > "$D/pc-bridge.cmd"

# 4. 起動用のファイル（Windows の .NET Framework の csc.exe。窓の無い形 /target:winexe）
WB=$(mktemp -d -p /mnt/c/Users/Public 2>/dev/null || mktemp -d)
cp pc-bridge/launcher/Launcher.cs "$WB/"
"$CSC" -nologo -optimize -target:winexe -r:System.Windows.Forms.dll \
  -out:"$(wslpath -w "$WB/launcher.exe")" "$(wslpath -w "$WB/Launcher.cs")" >/dev/null
cp "$WB/launcher.exe" "$D/GlassPort PC Bridge.exe"
rm -rf "$WB"

# 5. 確かめ：構文、秘密の鍵らしい文（公開に書かない名前は scripts/publish/prepare.sh が見る）
node --check "$D/app/server.mjs"
node --check "$D/app/pc-bridge.mjs"
if grep -rlE 'BEGIN (EC |RSA |)PRIVATE KEY' "$D/app" "$D"/*.md >/dev/null; then echo "秘密の鍵らしい文が入っています"; exit 1; fi

# 6. zip にする
mkdir -p "$OUT_DIR"
ZIP="$OUT_DIR/$NAME.zip"
rm -f "$ZIP"
python3 - "$STAGE" "$NAME" "$ZIP" <<'EOF'
import os, sys, zipfile
stage, name, out = sys.argv[1:]
with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for base, _, files in os.walk(os.path.join(stage, name)):
        for f in sorted(files):
            p = os.path.join(base, f)
            z.write(p, os.path.relpath(p, stage))
EOF
rm -rf "$STAGE"
echo "node: $NODE_VERSION ($NODE_DIR)"
echo "zip:  $ZIP"
echo "size: $(stat -c %s "$ZIP") bytes"
sha256sum "$ZIP"
