// KeyPort の試験の相手（エミュレーターから 10.0.2.2 で届く）。
//   http  :8790  /echo（受け取ったメソッド・ヘッダー・パス・クエリ・本文を JSON で返す。count は呼ばれた回数）
//         /fail（500）/redirect（302）/big（6 MB）/mid（1.5 MB）/slow（3 秒待つ）/conflict（409 と JSON）/missing（404 と JSON）
//         /hdrs（ETag・X-Upstream-A・X-Upstream-B・X-Other・Set-Cookie を付けて返す）
//   https :8791  自前の CA の証明書。クライアント証明書が無いと断る（mTLS）
const http = require('http'), https = require('https'), fs = require('fs'), path = require('path')
const dir = __dirname
let count = 0
function handler(req, res) {
  const chunks = []
  req.on('data', c => chunks.push(c))
  req.on('end', () => respond(req, res, Buffer.concat(chunks).toString('utf8')))
}
function respond(req, res, body) {
  const u = new URL(req.url, 'http://x')
  const json = (status, obj) => { res.writeHead(status, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)) }
  if (u.pathname.endsWith('/fail')) { res.writeHead(500); return res.end('fail') }
  if (u.pathname.endsWith('/conflict')) return json(409, { message: 'sha does not match', got: body })
  if (u.pathname.endsWith('/missing')) return json(404, { message: 'Not Found' })
  if (u.pathname.endsWith('/redirect')) { res.writeHead(302, { Location: 'https://example.com/login' }); return res.end() }
  if (u.pathname.endsWith('/big')) { res.writeHead(200, { 'Content-Type': 'application/octet-stream' }); return res.end(Buffer.alloc(6 * 1024 * 1024)) }
  if (u.pathname.endsWith('/mid')) { res.writeHead(200, { 'Content-Type': 'application/octet-stream' }); return res.end(Buffer.alloc(1536 * 1024)) }
  if (u.pathname.endsWith('/slow')) { setTimeout(() => json(200, { slow: true }), 3000); return }
  if (u.pathname.endsWith('/hdrs')) {
    res.writeHead(200, { 'Content-Type': 'application/json', ETag: '"v1"', 'X-Upstream-A': 'a', 'X-Upstream-B': 'b', 'X-Other': 'o', 'Set-Cookie': 'sid=1' })
    return res.end('{}')
  }
  count++
  json(200, { method: req.method, body, path: u.pathname, query: u.search, count, headers: req.headers, clientCert: req.socket.getPeerCertificate ? (req.socket.getPeerCertificate().subject || null) : null })
}
http.createServer(handler).listen(8790, '0.0.0.0')
https.createServer({
  key: fs.readFileSync(path.join(dir, 'pki/server.key')), cert: fs.readFileSync(path.join(dir, 'pki/server.crt')),
  ca: fs.readFileSync(path.join(dir, 'pki/ca.crt')), requestCert: true, rejectUnauthorized: true,
}, handler).listen(8791, '0.0.0.0')
console.log('keyport test server on 8790 (http) and 8791 (https mTLS)')
