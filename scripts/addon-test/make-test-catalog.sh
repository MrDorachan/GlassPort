#!/usr/bin/env bash
# 試験用の目録を作る：署名する前のアドオンの zip を試験用の鍵で署名し、catalog.json を書く。
#   bash scripts/addon-test/make-test-catalog.sh <出力のフォルダ> <署名する前の zip>…
# → <出力のフォルダ>/test-catalog/catalog.json と <id>-<版>.addon
#
# debug 版のビルド（app の makeTestCatalog）がこれを呼んで、アプリに同梱する（asset:test-catalog/）。
# 試験では、同じものを PC の http サーバーで配って、取得の流れを確かめる（scripts/addon-test/catalog.sh）。
# 署名は addon-signing/cli（installDist 済み）で行う。試験用の鍵は秘密ではない（addon-signing/testkeys/README.md）。
set -e
cd "$(dirname "$0")/../.."
OUT=$1
shift
K=addon-signing/testkeys
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
PW=test-only-not-secret
D=$OUT/test-catalog
mkdir -p "$D"
ENTRIES=$(mktemp)
for ZIP in "$@"; do
  # 1 行の JSON にする（下で 1 行ずつ読むため）
  M=$(unzip -p "$ZIP" manifest.json | python3 -c 'import json,sys; print(json.dumps(json.load(sys.stdin), ensure_ascii=False))')
  ID=$(printf '%s' "$M" | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])')
  VER=$(printf '%s' "$M" | python3 -c 'import json,sys; print(json.load(sys.stdin)["version"])')
  F=$D/$ID-$VER.addon
  rm -f "$F"
  printf '%s\n' "$PW" | "$S" sign --key "$K/test-dev.key.pem" --pub "$K/test-dev.pub" --cert "$K/test-dev-cert" \
    --in "$ZIP" --out "$F" >/dev/null 2>&1
  printf '%s\t%s\n' "$F" "$M" >> "$ENTRIES"
done
python3 - "$ENTRIES" "$D/catalog.json" <<'EOF'
import hashlib, json, os, sys
entries, out = sys.argv[1], sys.argv[2]
addons = []
for line in open(entries, encoding="utf-8"):
    path, manifest = line.rstrip("\n").split("\t", 1)
    m = json.loads(manifest)
    data = open(path, "rb").read()
    addons.append({
        "id": m["id"], "name": m.get("name", {}), "summary": m.get("summary", {}),
        "version": m["version"], "versionCode": m["versionCode"],
        "url": os.path.basename(path), "sha256": hashlib.sha256(data).hexdigest(), "size": len(data),
        "developer": "test", "permissions": m.get("permissions", []), "minBackend": m.get("minBackend", "0"),
    })
catalog = {
    "schema": 1,
    "addons": addons,
    "apps": [{
        "id": "tune-glance", "name": "Tune Glance",
        "summary": {"en": "Shows the song playing and its lyrics on Even G2.",
                    "ja": "再生中の曲と歌詞を、Even G2 に表示するアプリです。"},
        "addons": ["tuneglance"],
    }],
}
json.dump(catalog, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
EOF
rm -f "$ENTRIES"
