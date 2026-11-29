#!/usr/bin/env bash
# 試験用の鍵（addon-signing/testkeys/）を作り直す。ふだんは使わない（作ったものをリポジトリに入れてある）。
# 作り直したら、test-root.pub の中身を app/src/debug/.../addon/BuildTrust.kt に貼り直す。
#
# 試験用の鍵は秘密ではない（パスワードも下に書いてある）。debug 版の本体だけが信頼し、
# 公開する版（release）は信頼しない。本物の鍵（ルート鍵・開発者の鍵）をここに置かないこと。
set -e
cd "$(dirname "$0")/../.."
K=addon-signing/testkeys
S=addon-signing/cli/build/install/addon-sign/bin/addon-sign
PW=test-only-not-secret

./gradlew --no-daemon -q -p addon-signing :cli:installDist
rm -rf "$K"
mkdir -p "$K"
printf '%s\n%s\n' "$PW" "$PW" | "$S" keygen --out "$K/test-root"
printf '%s\n%s\n' "$PW" "$PW" | "$S" keygen --out "$K/test-dev"
printf '%s\n' "$PW" | "$S" cert --root-key "$K/test-root.key.pem" --root-id test-root \
  --dev-pub "$K/test-dev.pub" --developer test --name "Test developer" \
  --addons hello,tuneglance,relay,tapeport,keyport --days 36500 --from 2026-01-01 --out "$K/test-dev-cert"
echo "test-root.pub：$(cat "$K/test-root.pub")"
