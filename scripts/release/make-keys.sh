#!/usr/bin/env bash
# GlassPort の鍵を 4 つ作る（最初の 1 回だけ）。パスワードは 2 種類。
#   bash scripts/release/make-keys.sh <鍵を置くフォルダ（リポジトリの外）>
#
# 1 アプリの鍵（app.jks）                       … パスワード A（Android が、アップデートが同じ作者のものかを確かめる）
# 2 アドオンの親鍵（addon-root-1）               … パスワード B（アドオンを作ってよい人の証明書に署名する）
# 3 アドオンの親鍵の予備（addon-root-2）          … パスワード B（2 をなくしたときに使う。USB にしまう）
# 4 アドオンの署名の鍵（addon-dev）＋ 証明書      … パスワード B（アドオンを出すたびに署名する）
#
# 鍵と keystore.properties（パスワード A を含む）は Git に入れない。最後に、本体に入れる公開鍵を addon-public-keys.txt に書く。
set -e
cd "$(dirname "$0")/../.."
DIR=${1:?鍵を置くフォルダを指定してください（リポジトリの外）}
case "$(realpath -m "$DIR")" in
  "$(realpath .)"*) echo "鍵のフォルダがリポジトリの中です。リポジトリの外を指定してください：$DIR"; exit 1 ;;
esac
if [ -e "$DIR/app.jks" ] || [ -e "$DIR/addon-root-1.key.pem" ]; then echo "このフォルダには、もう鍵があります（上書きしません）：$DIR"; exit 1; fi
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
[ -x "$S" ] || ./gradlew --no-daemon -q -p addon-signing :cli:installDist

ask() { # ask <名前> → 変数 PW
  while true; do
    read -r -s -p "$1（12 文字以上）：" P1; echo
    read -r -s -p "もう一度：" P2; echo
    if [ "$P1" != "$P2" ]; then echo "2 回の入力が違います。もう一度入れてください"; continue; fi
    if [ ${#P1} -lt 12 ]; then echo "12 文字以上にしてください"; continue; fi
    PW=$P1; break
  done
}
echo "パスワードを 2 種類決めます。どちらもこれから先のリリースで使うので、保管してください。"
echo
ask "パスワード A：アプリの鍵のパスワード"; PA=$PW
echo
ask "パスワード B：アドオンの鍵（3 つ共通）のパスワード"; PB=$PW
echo
mkdir -p "$DIR"

echo "== 1 アプリの鍵 =="
keytool -genkeypair -keystore "$DIR/app.jks" -storetype PKCS12 -alias glassport -keyalg EC -groupname secp256r1 \
  -validity 10950 -dname "CN=MrDorachan, O=GlassPort" -storepass "$PA" -keypass "$PA" >/dev/null
printf 'storeFile=%s\nstorePassword=%s\nkeyAlias=glassport\nkeyPassword=%s\n' "$DIR/app.jks" "$PA" "$PA" > keystore.properties
chmod 600 keystore.properties

echo "== 2〜4 アドオンの鍵 =="
for n in addon-root-1 addon-root-2 addon-dev; do
  printf '%s\n%s\n' "$PB" "$PB" | "$S" keygen --out "$DIR/$n" >/dev/null 2>&1
done
printf '%s\n' "$PB" | "$S" cert --root-key "$DIR/addon-root-1.key.pem" --root-id root-1 --dev-pub "$DIR/addon-dev.pub" \
  --developer mrdorachan --name MrDorachan --addons tuneglance --days 365 --out "$DIR/addon-dev-cert" >/dev/null 2>&1
{
  echo "root-1 $(tr -d '\r\n' < "$DIR/addon-root-1.pub")"
  echo "root-2 $(tr -d '\r\n' < "$DIR/addon-root-2.pub")"
} > "$DIR/addon-public-keys.txt"
ls -l "$DIR"
echo "鍵ができました。3 アドオンの親鍵の予備（addon-root-2.key.pem）は、あとで USB に移します。"

# --then-build：続けて、公開鍵を本体に入れ、リリース物を作る（パスワード B をもう一度聞かない）
if [ "$2" = "--then-build" ]; then
  echo
  echo "== 公開鍵を本体に入れる =="
  python3 scripts/release/set-official-keys.py "$DIR/addon-public-keys.txt" \
    "$("$S" fingerprint --pub "$DIR/addon-root-1.pub")" "$("$S" fingerprint --pub "$DIR/addon-root-2.pub")"
  KEYS="$DIR" ADDON_PW="$PB" bash scripts/release/build-release.sh
fi
