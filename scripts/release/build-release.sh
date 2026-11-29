#!/usr/bin/env bash
# リリース物を作る：アプリ（release と検証用の rc）、署名した公式のアドオン（新しい版のものだけ）、公式の一覧（catalog/）、検証用の一覧（rc-catalog）。
#   KEYS=<鍵のフォルダ> bash scripts/release/build-release.sh
# rc をスマホで試すときは RC_CATALOG_URL=http://<PC の LAN の IP>:8000/ も付ける（rc が検証用の一覧を読む場所。既定は 10.0.2.2）。
# 途中で、アドオンの鍵のパスワード（パスワード B）を聞かれる（環境変数 ADDON_PW があれば聞かない）。鍵の作り方は make-keys.sh。
# 出力：build/release/<バージョン>/（Releases に上げる APK・.addon・ライセンスのファイル）、
#       build/release/<バージョン>/rc/（検証用の rc の APK と rc-catalog。上げない）と、リポジトリの catalog/（GitHub に置く公式の一覧）。
set -e
cd "$(dirname "$0")/../.."
K=${KEYS:?鍵のフォルダを KEYS で指定してください}
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
[ -f keystore.properties ] || { echo "keystore.properties がありません。先に scripts/release/make-keys.sh を動かしてください"; exit 1; }
VER=$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts)
# 公式のアドオン（catalog に載せるもの）。版が catalog/catalog.json と同じものは、上げ済みのものをそのまま使う（署名し直さない）。
# 一部だけを出すときは ADDONS="keyport" のように指定する。指定しなかったアドオンの一覧の行は、今の catalog.json のまま残す
ADDONS=${ADDONS:-"tuneglance tapeport keyport"}
# 出力先は始めに消して作り直す。前の回の物（上げる前の .addon など）を残したいときは RELEASE_OUT で別の場所にする
OUT=${RELEASE_OUT:-build/release/$VER}
REPO=MrDorachan/GlassPort

echo "== ビルド（GlassPort $VER、アドオン：$ADDONS） =="
TASKS=""
for a in $ADDONS; do TASKS="$TASKS :addons:$a:packAddon"; done
# ビルドが失敗したら止める（パイプの後ろの grep・tail の終了コードで見逃さない）
BUILDLOG=$(mktemp)
./gradlew --no-daemon -q clean assembleRelease assembleRc ${RC_CATALOG_URL:+-PrcCatalogUrl=$RC_CATALOG_URL} $TASKS > "$BUILDLOG" 2>&1 \
  || { grep -v '^w:' "$BUILDLOG" | tail -30; echo "ビルドが失敗しました"; exit 1; }
grep -v '^w:' "$BUILDLOG" | tail -20 || true
./gradlew --no-daemon -q -p addon-signing :cli:installDist

RC=$OUT/rc
rm -rf "$OUT"; mkdir -p "$RC/rc-catalog" catalog
cp app/build/outputs/apk/release/app-release.apk "$OUT/GlassPort-$VER.apk"
cp app/build/outputs/apk/rc/app-rc.apk "$RC/GlassPort-$VER-rc.apk"
cp LICENSE "$OUT/LICENSE"
cp third_party/media-bridge/LICENSE "$OUT/LICENSE-media-bridge.txt"

# 新しい版のアドオン（catalog の版と違うもの）だけを署名する
NEW=""
for a in $ADDONS; do
  AV=$(python3 -c "import json;print(json.load(open('addons/$a/manifest.json'))['version'])")
  OLD=$(python3 -c "
import json
try:
    c=json.load(open('catalog/catalog.json'))
    print(next((e['version'] for e in c['addons'] if e['id']=='$a'),''))
except FileNotFoundError:
    print('')")
  if [ "$AV" != "$OLD" ]; then NEW="$NEW $a"; fi
done
echo "新しく署名するアドオン：${NEW:-なし}"

if [ -n "$NEW" ] || [ ! -f catalog/revoked.json ]; then
  if [ -z "$ADDON_PW" ]; then read -r -s -p "パスワード B（アドオンの鍵）：" ADDON_PW; echo; fi
fi
for a in $NEW; do
  AV=$(python3 -c "import json;print(json.load(open('addons/$a/manifest.json'))['version'])")
  echo "== $a $AV に署名 =="
  ADDON=$OUT/$a-$AV.addon
  printf '%s\n' "$ADDON_PW" | "$S" sign --key "$K/addon-dev.key.pem" --pub "$K/addon-dev.pub" --cert "$K/addon-dev-cert" \
    --in addons/$a/build/addon/$a-unsigned.zip --out "$ADDON" >/dev/null 2>&1 || { echo "署名できませんでした（パスワード B が違うか、開発者の証明書に $a が入っていない）"; exit 1; }
  "$S" verify --root "$K/addon-root-1.pub,$K/addon-root-2.pub" --root-id root-1,root-2 --in "$ADDON"
done

if [ ! -f catalog/revoked.json ]; then
  echo "== 失効の一覧（初回だけ） =="
  printf '%s\n' "$ADDON_PW" | "$S" revoke --root-key "$K/addon-root-1.key.pem" --root-id root-1 --dir catalog --empty true >/dev/null 2>&1
fi

echo "== 一覧 =="
python3 - "$OUT" "$REPO" "$RC/rc-catalog" "$ADDONS" <<'PY'
import hashlib, json, os, shutil, sys, urllib.request
out, repo, rcdir, ids = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4].split()
try:
    old = {e["id"]: e for e in json.load(open("catalog/catalog.json", encoding="utf-8"))["addons"]}
except FileNotFoundError:
    old = {}
entries, rc_entries = [], []
for i in ids:
    m = json.load(open(f"addons/{i}/manifest.json", encoding="utf-8"))
    name = f"{i}-{m['version']}.addon"
    path = os.path.join(out, name)
    if os.path.exists(path):
        d = open(path, "rb").read()
        e = {"id": m["id"], "name": m["name"], "summary": m["summary"], "version": m["version"], "versionCode": m["versionCode"],
             "url": f"https://github.com/{repo}/releases/download/{m['id']}-v{m['version']}/{name}",
             "sha256": hashlib.sha256(d).hexdigest(), "size": len(d), "developer": "mrdorachan",
             "permissions": m.get("permissions", []), "minBackend": m["minBackend"]}
        shutil.copy(path, rcdir)
        rc_entries.append(dict(e, url=name))
    else:
        e = old[i]  # 上げ済みの版をそのまま
        urllib.request.urlretrieve(e["url"], os.path.join(rcdir, name))
        d = open(os.path.join(rcdir, name), "rb").read()
        assert hashlib.sha256(d).hexdigest() == e["sha256"], f"{name} の SHA-256 が一覧と違う"
        rc_entries.append(dict(e, url=name))
    entries.append(e)
# ADDONS に無い公式のアドオンは、今の一覧の行をそのまま残す（並びも今の一覧のまま。新しいものは後ろ）
done = {e["id"] for e in entries}
kept = [e for i, e in old.items() if i not in done]
order = list(old) + [e["id"] for e in entries if e["id"] not in old]
entries = sorted(entries + kept, key=lambda e: order.index(e["id"]))
all_apps = [{"id": "tune-glance", "name": "Tune Glance",
         "summary": {"en": "Shows the song playing and its lyrics on Even G2.", "ja": "再生中の曲と歌詞を、Even G2 に表示するアプリです。"},
         "addons": ["tuneglance"]},
        {"id": "pocket-tape", "name": "Pocket Tape",
         "summary": {"en": "Records with the Even G2 microphone and saves the recordings on this phone.", "ja": "Even G2 のマイクで録音し、このスマホに保存するアプリです。"},
         "addons": ["tapeport"]}]
# 載せるアドオンがそろっているアプリだけを載せる
listed = {e["id"] for e in entries}
apps = [a for a in all_apps if all(x in listed for x in a["addons"])]
def write(path, es):
    json.dump({"schema": 1, "addons": es, "apps": apps}, open(path, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
write("catalog/catalog.json", entries)
write(os.path.join(rcdir, "catalog.json"), rc_entries)
for f in ("revoked.json", "revoked.json.sig"):
    shutil.copy(os.path.join("catalog", f), rcdir)
print("OK", ", ".join(f"{e['id']} {e['version']}" for e in entries))
PY
ls -l "$OUT" "$RC" "$RC/rc-catalog" catalog
echo
echo "検証用の一覧を配るには：cd $RC/rc-catalog && python3 -m http.server 8000"
