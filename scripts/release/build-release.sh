#!/usr/bin/env bash
# リリース物を作る：アプリ（release と検証用の rc）、署名した TunePort、公式の一覧（catalog/）、検証用の一覧（rc-catalog）。
#   KEYS=<鍵のフォルダ> bash scripts/release/build-release.sh
# 途中で、アドオンの鍵のパスワード（パスワード B）を聞かれる（環境変数 ADDON_PW があれば聞かない）。鍵の作り方は make-keys.sh。
# 出力：build/release/<バージョン>/（Releases に上げる APK・.addon・ライセンスのファイル）、
#       build/release/<バージョン>/rc/（検証用の rc の APK と rc-catalog。上げない）と、リポジトリの catalog/（GitHub に置く公式の一覧）。
set -e
cd "$(dirname "$0")/../.."
K=${KEYS:?鍵のフォルダを KEYS で指定してください}
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
[ -f keystore.properties ] || { echo "keystore.properties がありません。先に scripts/release/make-keys.sh を動かしてください"; exit 1; }
VER=$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts)
AVER=$(python3 -c 'import json;print(json.load(open("addons/tuneglance/manifest.json"))["version"])')
OUT=build/release/$VER
REPO=MrDorachan/GlassPort
echo "== ビルド（GlassPort $VER、TunePort $AVER） =="
./gradlew --no-daemon -q clean assembleRelease assembleRc :addons:tuneglance:packAddon 2>&1 | grep -v '^w:' | tail -20
./gradlew --no-daemon -q -p addon-signing :cli:installDist
RC=$OUT/rc
rm -rf "$OUT"; mkdir -p "$RC/rc-catalog" catalog
cp app/build/outputs/apk/release/app-release.apk "$OUT/GlassPort-$VER.apk"
cp app/build/outputs/apk/rc/app-rc.apk "$RC/GlassPort-$VER-rc.apk"
cp LICENSE "$OUT/LICENSE"
cp third_party/media-bridge/LICENSE "$OUT/LICENSE-media-bridge.txt"

if [ -z "$ADDON_PW" ]; then read -r -s -p "パスワード B（アドオンの鍵）：" ADDON_PW; echo; fi
echo "== TunePort に署名 =="
ADDON=$OUT/tuneglance-$AVER.addon
printf '%s\n' "$ADDON_PW" | "$S" sign --key "$K/addon-dev.key.pem" --pub "$K/addon-dev.pub" --cert "$K/addon-dev-cert" \
  --in addons/tuneglance/build/addon/tuneglance-unsigned.zip --out "$ADDON" >/dev/null 2>&1 || { echo "署名できませんでした（パスワード B が違う）"; exit 1; }
"$S" verify --root "$K/addon-root-1.pub,$K/addon-root-2.pub" --root-id root-1,root-2 --in "$ADDON"

if [ ! -f catalog/revoked.json ]; then
  echo "== 失効の一覧（初回だけ） =="
  printf '%s\n' "$ADDON_PW" | "$S" revoke --root-key "$K/addon-root-1.key.pem" --root-id root-1 --dir catalog --empty true >/dev/null 2>&1
fi

echo "== 一覧 =="
python3 - "$ADDON" "$REPO" "$RC/rc-catalog" <<'EOF'
import hashlib, json, os, shutil, sys
addon, repo, rcdir = sys.argv[1:4]
m = json.load(open("addons/tuneglance/manifest.json", encoding="utf-8"))
d = open(addon, "rb").read()
name = os.path.basename(addon)
entry = {"id": m["id"], "name": m["name"], "summary": m["summary"], "version": m["version"], "versionCode": m["versionCode"],
         "url": f"https://github.com/{repo}/releases/download/{m['id']}-v{m['version']}/{name}",
         "sha256": hashlib.sha256(d).hexdigest(), "size": len(d), "developer": "mrdorachan",
         "permissions": m.get("permissions", []), "minBackend": m["minBackend"]}
apps = [{"id": "tune-glance", "name": "Tune Glance",
         "summary": {"en": "Shows the song playing and its lyrics on Even G2.", "ja": "再生中の曲と歌詞を、Even G2 に表示するアプリです。"},
         "addons": [m["id"]]}]
def write(path, e):
    json.dump({"schema": 1, "addons": [e], "apps": apps}, open(path, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
write("catalog/catalog.json", entry)
write(os.path.join(rcdir, "catalog.json"), dict(entry, url=name))
shutil.copy(addon, rcdir)
for f in ("revoked.json", "revoked.json.sig"):
    shutil.copy(os.path.join("catalog", f), rcdir)
print("OK", entry["sha256"][:12])
EOF
ls -l "$OUT" "$RC" "$RC/rc-catalog" catalog
echo
echo "検証用の一覧を配るには：cd $RC/rc-catalog && python3 -m http.server 8000"
