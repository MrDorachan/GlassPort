# 試験用の CA・クライアント証明書（.p12、パスワード test）を、引数のフォルダに作る（openssl が要る）
set -e
mkdir -p "$1"; cd "$1"
[ -f client.p12 ] && exit 0
openssl req -x509 -newkey rsa:2048 -nodes -keyout ca.key -out ca.crt -days 30 -subj "/CN=bridge-test-ca" 2>/dev/null
openssl req -newkey rsa:2048 -nodes -keyout client.key -out client.csr -subj "/CN=bridge-test-client" 2>/dev/null
openssl x509 -req -in client.csr -CA ca.crt -CAkey ca.key -CAcreateserial -out client.crt -days 30 2>/dev/null
openssl pkcs12 -export -inkey client.key -in client.crt -out client.p12 -passout pass:test -keypbe AES-256-CBC -certpbe AES-256-CBC -macalg sha256
