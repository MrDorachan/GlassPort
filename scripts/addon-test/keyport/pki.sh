# 試験用の CA・サーバー証明書（10.0.2.2）・クライアント証明書（.p12、パスワード test）を作る
set -e
cd "$(dirname "$0")"; mkdir -p pki; cd pki
[ -f client.p12 ] && exit 0
openssl req -x509 -newkey rsa:2048 -nodes -keyout ca.key -out ca.crt -days 30 -subj "/CN=keyport-test-ca" 2>/dev/null
openssl req -newkey rsa:2048 -nodes -keyout server.key -out server.csr -subj "/CN=10.0.2.2" 2>/dev/null
printf "subjectAltName=IP:10.0.2.2\n" > san.ext
openssl x509 -req -in server.csr -CA ca.crt -CAkey ca.key -CAcreateserial -out server.crt -days 30 -extfile san.ext 2>/dev/null
openssl req -newkey rsa:2048 -nodes -keyout client.key -out client.csr -subj "/CN=keyport-test-client" 2>/dev/null
openssl x509 -req -in client.csr -CA ca.crt -CAkey ca.key -CAcreateserial -out client.crt -days 30 2>/dev/null
openssl pkcs12 -export -inkey client.key -in client.crt -out client.p12 -passout pass:test -keypbe AES-256-CBC -certpbe AES-256-CBC -macalg sha256
echo "pki ok"
