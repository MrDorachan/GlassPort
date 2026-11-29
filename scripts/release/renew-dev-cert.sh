#!/usr/bin/env bash
# 開発者の証明書（addon-dev-cert）を作り直す。公式のアドオンを足したときと、期限が 2 か月を切ったときに使う。
#   KEYS=<鍵のフォルダ> bash scripts/release/renew-dev-cert.sh
# 入れるアドオンの id は ADDONS（build-release.sh の ADDONS より多くてよい）。前の証明書は <鍵のフォルダ>/addon-dev-cert.bak-<日付> に残す。
# パスワード B を聞かれる（環境変数 ADDON_PW があれば聞かない）。
set -e
cd "$(dirname "$0")/../.."
K=${KEYS:?鍵のフォルダを KEYS で指定してください}
ADDONS=${ADDONS:-"tuneglance tapeport keyport"}
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
./gradlew --no-daemon -q -p addon-signing :cli:installDist
if [ -z "$ADDON_PW" ]; then read -r -s -p "パスワード B（アドオンの鍵）：" ADDON_PW; echo; fi
BAK="$K/addon-dev-cert.bak-$(date +%Y%m%d-%H%M)"
[ -d "$K/addon-dev-cert" ] && cp -r "$K/addon-dev-cert" "$BAK" && echo "前の証明書を $BAK に残しました"
printf '%s\n' "$ADDON_PW" | "$S" cert --root-key "$K/addon-root-1.key.pem" --root-id root-1 --dev-pub "$K/addon-dev.pub" \
  --developer mrdorachan --name MrDorachan --addons "$(echo $ADDONS | tr ' ' ',')" --days 365 --out "$K/addon-dev-cert" >/dev/null 2>&1 \
  || { echo "作れませんでした（パスワード B が違う）"; exit 1; }
grep -o '"addons":[^]]*]' "$K/addon-dev-cert/developer.cert.json" || true
grep -o '"notAfter":"[^"]*"' "$K/addon-dev-cert/developer.cert.json" || true
echo "OK"
