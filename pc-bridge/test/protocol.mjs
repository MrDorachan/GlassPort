// GlassPort PC ブリッジの口の試験（スマホの代わりに Node で呼ぶ）。
// 使い方：GLASSPORT_BRIDGE_PLAIN=1 GLASSPORT_BRIDGE_POLL_HOLD_MS=1000 で server.mjs を動かしてから node test/protocol.mjs
//   連携（本体の PC 連携、X25519 と P-256）→ 待ち受けの返事で登録 API が届く（暗号を解く）→ 同じ版なら待って空 → 直すとすぐ届く → 解除
//   TapePort：未取得の一覧 →［取得］で「送って」→ 4MB ずつ（途中で切って続きから）→ 署名の誤り・時刻切れ・SHA-256 の違いは断る
//   → 保存先に届く → API で一覧・音・記録 → 自動の取得 → 保存先の変更 → スマホからの解除
import http from 'node:http'
import https from 'node:https'
import crypto from 'node:crypto'
import path from 'node:path'
import fs from 'node:fs'
import os from 'node:os'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
const CLI = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'pc-bridge.mjs')

const UI = process.env.UI || 'http://127.0.0.1:8780'
const PHONE_HOST = process.env.PHONE_HOST || '127.0.0.1'
const PHONE_PORT = Number(process.env.PHONE_PORT || 8781)
let pass = 0, fail = 0
const check = (name, ok, got) => {
  if (ok) { pass++; console.log('PASS ' + name) } else { fail++; console.log('FAIL ' + name + '\n     実際: ' + JSON.stringify(got)?.slice(0, 300)) }
}

async function ui(method, p, body, headers = { 'Content-Type': 'application/json' }) {
  const r = await fetch(UI + p, { method, headers, body: body && JSON.stringify(body) })
  return { status: r.status, json: await r.json().catch(() => null) }
}

/** スマホの口を呼び、証明書の公開鍵の SHA-256 も返す（証明書は確かめず、あとで値を比べる） */
function phone(method, p, body) {
  return new Promise((resolve, reject) => {
    const req = https.request({ host: PHONE_HOST, port: PHONE_PORT, path: p, method, rejectUnauthorized: false, headers: { 'Content-Type': 'application/json' } }, (res) => {
      const cert = res.socket.getPeerX509Certificate?.()
      const pin = cert ? crypto.createHash('sha256').update(cert.publicKey.export({ format: 'der', type: 'spki' })).digest('hex').toUpperCase() : null
      const chunks = []
      res.on('data', (c) => chunks.push(c))
      res.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8')
        let json = null
        try { json = text ? JSON.parse(text) : null } catch {}
        resolve({ status: res.statusCode, json, pin, cert })
      })
    })
    req.on('error', reject)
    if (body) req.end(JSON.stringify(body)); else req.end()
  })
}

/** スマホの口を、ヘッダーと本文（バイト）を付けて呼ぶ */
function phoneRaw(method, p, body, headers = {}) {
  return new Promise((resolve, reject) => {
    const req = https.request({ host: PHONE_HOST, port: PHONE_PORT, path: p, method, rejectUnauthorized: false,
      headers: { 'Content-Type': 'application/octet-stream', ...headers, ...(body ? { 'Content-Length': body.length } : {}) } }, (res) => {
      const chunks = []
      res.on('data', (c) => chunks.push(c))
      res.on('end', () => {
        let json = null
        try { json = JSON.parse(Buffer.concat(chunks).toString('utf8')) } catch {}
        resolve({ status: res.statusCode, json })
      })
    })
    req.on('error', (e) => resolve({ status: 0, json: null, error: e.code }))
    req.end(body || undefined)
  })
}

function pairKeys(curve) {
  const kp = curve === 'p256' ? crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' }) : crypto.generateKeyPairSync('x25519')
  return { ...kp, spki: kp.publicKey.export({ format: 'der', type: 'spki' }).toString('base64url') }
}

function derive(priv, pcSpkiB64, code, pin) {
  const pub = crypto.createPublicKey({ key: Buffer.from(pcSpkiB64, 'base64url'), format: 'der', type: 'spki' })
  const secret = crypto.diffieHellman({ privateKey: priv, publicKey: pub })
  return Buffer.from(crypto.hkdfSync('sha256', secret, Buffer.from(code), Buffer.from('keyport-setup/1' + pin), 32))
}

function open(key, aad, j) {
  const data = Buffer.from(j.data, 'base64url')
  const d = crypto.createDecipheriv('aes-256-gcm', key, Buffer.from(j.iv, 'base64url'))
  d.setAAD(Buffer.from(aad))
  d.setAuthTag(data.subarray(data.length - 16))
  return JSON.parse(Buffer.concat([d.update(data.subarray(0, data.length - 16)), d.final()]).toString('utf8'))
}

// 画面の API
check('本文が JSON でない書き込みは断る（415）', (await fetch(UI + '/api/apis/x', { method: 'PUT', headers: { 'Content-Type': 'text/plain' }, body: '{}' })).status === 415)
check('ほかのページ（Origin が違う）からの要求は断る（403）', (await ui('PUT', '/api/apis/x', { id: 'x' }, { 'Content-Type': 'application/json', Origin: 'https://evil.example' })).status === 403)
check('同じ口の Origin は通る', (await ui('GET', '/api/apis', null, { Origin: new URL(UI).origin })).status === 200)
const hostStatus = await new Promise((resolve, reject) => {
  const u = new URL(UI + '/api/state')
  http.get({ host: u.hostname, port: u.port, path: u.pathname, headers: { Host: 'evil.example:8780' } }, (res) => { res.resume(); resolve(res.statusCode) }).on('error', reject)
})
check('画面の API は Host が違うと断る', hostStatus === 403, hostStatus)
check('http の URL は保存できない', (await ui('PUT', '/api/apis/a1', { baseUrl: 'http://x.example', methods: ['GET'] })).json?.error === 'url')
check('使える方法が無いと保存できない', (await ui('PUT', '/api/apis/a1', { baseUrl: 'https://x.example', methods: [] })).json?.error === 'methods')
check('トークンが無いと保存できない', (await ui('PUT', '/api/apis/a1', { baseUrl: 'https://x.example', methods: ['GET'], auth: 'bearer' })).json?.error === 'token')
check('前の種類（cf-access）は受け付けない', (await ui('PUT', '/api/apis/a1', { baseUrl: 'https://x.example', methods: ['GET'], auth: 'cf-access' })).json?.error === 'auth')
let r = await ui('PUT', '/api/apis/answer', { label: '答えを書き込む', description: 'status に答えを書く', baseUrl: 'https://api.example/repos/o/r/contents/', methods: ['GET', 'PUT'], auth: 'bearer', token: 'tok-setup-1' })
check('登録 API を作れる（201。トークンは返さない）', r.status === 201 && r.json.hasSecret === true && !('secret' in r.json), r)
r = await ui('PUT', '/api/apis/answer', { id: 'answer', label: '答えを書き込む', description: 'status に答えを書く', baseUrl: 'https://api.example/repos/o/r/contents', methods: ['GET', 'PUT'], auth: 'bearer', token: '' })
check('トークンを空で保存すると前のトークンを使う', r.status === 200 && r.json.hasSecret === true, r)
let st = (await ui('GET', '/api/state')).json
check('状態に PC の名前と証明書の公開鍵の SHA-256 が出る', /^[0-9A-F]{64}$/.test(st.pc.pin) && st.pc.name, st.pc)
check('状態にトークンが出ない', !JSON.stringify(st).includes('tok-setup-1'))
r = await ui('GET', '/api/apis')
check('GET /api/apis に一覧（トークンは出ない）', r.status === 200 && r.json.length === 1 && r.json[0].id === 'answer' && r.json[0].hasSecret && !JSON.stringify(r.json).includes('tok-setup-1'), r.json)
check('GET /api/apis/answer', (await ui('GET', '/api/apis/answer')).json?.label === '答えを書き込む')
check('知らない呼び出し名は 404', (await ui('GET', '/api/apis/nope')).status === 404)
check('知らない呼び出し名の削除は 404', (await ui('DELETE', '/api/apis/nope')).status === 404)
check('GET /api/pc に名前と公開鍵の SHA-256', (await ui('GET', '/api/pc')).json?.pin === st.pc.pin)
check('GET /api/phones は空の一覧', JSON.stringify((await ui('GET', '/api/phones')).json) === '[]')

// ── 認証の種類：API キー（ヘッダーとクエリ、複数）・Basic 認証 ──
r = await ui('PUT', '/api/apis/keys', { baseUrl: 'https://keys.example/v1', methods: ['GET'], auth: 'apikey', keys: [{ in: 'header', name: 'x-api-key', value: 'hv-1' }, { in: 'query', name: 'appid', value: 'qv-2' }] })
check('API キー：ヘッダーとクエリの 2 つで作れる', r.status === 201 && r.json.auth === 'apikey' && JSON.stringify(r.json.keys) === JSON.stringify([{ in: 'header', name: 'x-api-key', hasValue: true }, { in: 'query', name: 'appid', hasValue: true }]), r.json)
check('API キー：値は返さない', !JSON.stringify((await ui('GET', '/api/apis/keys')).json).match(/hv-1|qv-2/))
r = await ui('PUT', '/api/apis/keys', { baseUrl: 'https://keys.example/v1', methods: ['GET'], auth: 'apikey', keys: [{ in: 'header', name: 'x-api-key' }, { in: 'query', name: 'appid' }] })
check('API キー：値を空で送ると保存している値のまま', r.status === 200 && r.json.hasSecret === true, r.json)
check('API キー：名前を変えた行は値が要る', (await ui('PUT', '/api/apis/keys', { baseUrl: 'https://keys.example/v1', methods: ['GET'], auth: 'apikey', keys: [{ in: 'header', name: 'x-other' }] })).json?.error === 'keyValue')
check('API キー：名前に使えない文字は断る', (await ui('PUT', '/api/apis/keys2', { baseUrl: 'https://keys.example/v1', methods: ['GET'], auth: 'apikey', keys: [{ in: 'header', name: 'bad name', value: 'v' }] })).json?.error === 'keyName')
check('API キー：1 つも無いと断る', (await ui('PUT', '/api/apis/keys2', { baseUrl: 'https://keys.example/v1', methods: ['GET'], auth: 'apikey', keys: [] })).json?.error === 'keys')
r = await ui('PUT', '/api/apis/basic', { baseUrl: 'https://basic.example', methods: ['GET'], auth: 'basic', user: 'me@example.com', password: 'pw-3' })
check('Basic 認証：ユーザー名は返し、パスワードは返さない', r.status === 201 && r.json.user === 'me@example.com' && r.json.hasSecret && !JSON.stringify(r.json).includes('pw-3'), r.json)
r = await ui('PUT', '/api/apis/notion', { baseUrl: 'https://api.notion.com/v1', methods: ['GET'], auth: 'bearer', token: 'tok-n',
  headers: [{ name: 'Notion-Version', value: '2026-03-11' }], passHeaders: ['X-Request-Id', 'X-Trace-*'] })
check('付けるヘッダーとアプリから渡すヘッダーを保存して返す（値も見せる）', r.status === 201 && JSON.stringify(r.json.headers) === JSON.stringify([{ name: 'Notion-Version', value: '2026-03-11' }]) && r.json.passHeaders.join() === 'X-Request-Id,X-Trace-*', r.json)
r = await ui('PUT', '/api/apis/notion', { baseUrl: 'https://api.notion.com/v1', methods: ['GET'], auth: 'bearer' })
check('ヘッダーの項目を送らなければ今のまま', r.json?.headers?.length === 1 && r.json.passHeaders.length === 2, r.json)
const badHdr = (body) => ui('PUT', '/api/apis/hdrbad', { baseUrl: 'https://x.example', methods: ['GET'], auth: 'none', ...body }).then((x) => x.json?.error)
check('付けるヘッダーに Authorization は使えない', (await badHdr({ headers: [{ name: 'Authorization', value: 'x' }] })) === 'headerReserved')
check('付けるヘッダーに API キーと同じ名前は使えない', (await ui('PUT', '/api/apis/hdrbad', { baseUrl: 'https://x.example', methods: ['GET'], auth: 'apikey', keys: [{ in: 'header', name: 'x-api-key', value: 'v' }], headers: [{ name: 'X-API-Key', value: 'x' }] })).json?.error === 'headerReserved')
check('付けるヘッダーの値に改行は使えない', (await badHdr({ headers: [{ name: 'X-A', value: 'a\nb' }] })) === 'headerValue')
check('アプリから渡すヘッダーに Cookie は使えない', (await badHdr({ passHeaders: ['Cookie'] })) === 'passReserved')
check('アプリから渡すヘッダーに X-Relay-Key は使えない', (await badHdr({ passHeaders: ['X-Relay-*'] })) === 'passReserved')
check('アプリから渡すヘッダーに認証のヘッダー（Authorization）は使えない', (await badHdr({ passHeaders: ['Authorization'] })) === 'passReserved')
check('アプリから渡すヘッダーの名前の形', (await badHdr({ passHeaders: ['bad name'] })) === 'passName')
await ui('DELETE', '/api/apis/notion')

// ── アプリに返すヘッダー・応答の時間と大きさ・キャッシュ・証明書 ──
// 試験用の CA とクライアント証明書（.p12、パスワード test）。PKI を指定しなければ、一時フォルダに openssl で作る
const PKI = process.env.PKI || fs.mkdtempSync(path.join(os.tmpdir(), 'bridge-pki-'))
if (!fs.existsSync(path.join(PKI, 'client.p12'))) {
  const mk = spawnSync('bash', [path.join(path.dirname(fileURLToPath(import.meta.url)), 'pki.sh'), PKI], { encoding: 'utf8' })
  if (mk.status !== 0) { console.log('試験用の証明書を作れません（openssl が要ります）：' + mk.stderr); process.exit(1) }
}
r = await ui('PUT', '/api/apis/resp', { baseUrl: 'https://r.example', methods: ['GET'], auth: 'none' })
check('応答の既定値（10・15 秒・5 MB・キャッシュ 300 秒、返すヘッダーと証明書なし）', r.json.connectSec === 10 && r.json.readSec === 15 && r.json.maxMb === 5 && r.json.cacheSec === 300 && r.json.returnHeaders.length === 0 && r.json.cert === null && r.json.ca === null, r.json)
r = await ui('PUT', '/api/apis/resp', { baseUrl: 'https://r.example', methods: ['GET'], auth: 'none', returnHeaders: ['ETag', 'X-RateLimit-*'], connectSec: 5, readSec: 60, maxMb: 20, cacheSec: 0 })
check('返すヘッダーと応答の値を保存', r.json.returnHeaders.join() === 'ETag,X-RateLimit-*' && r.json.connectSec === 5 && r.json.readSec === 60 && r.json.maxMb === 20 && r.json.cacheSec === 0, r.json)
const badResp = (b) => ui('PUT', '/api/apis/resp', { baseUrl: 'https://r.example', methods: ['GET'], auth: 'none', ...b }).then((x) => x.json?.error)
check('アプリに Set-Cookie は返せない', (await badResp({ returnHeaders: ['Set-Cookie'] })) === 'returnReserved')
check('アプリに Access-Control-* は返せない', (await badResp({ returnHeaders: ['Access-Control-*'] })) === 'returnReserved')
check('つなぐまでの時間は 30 秒まで', (await badResp({ connectSec: 31 })) === 'connectSec')
check('読み込みの時間は 120 秒まで', (await badResp({ readSec: 121 })) === 'readSec')
check('応答の大きさは 20 MB まで', (await badResp({ maxMb: 21 })) === 'maxMb')
check('応答の大きさは 1 MB から', (await badResp({ maxMb: 0 })) === 'maxMb')
check('数でない値は断る', (await badResp({ readSec: '15' })) === 'readSec')
const p12 = fs.readFileSync(path.join(PKI, 'client.p12')).toString('base64')
const caPem = fs.readFileSync(path.join(PKI, 'ca.crt'), 'utf8')
check('証明書のパスワードが違うと断る', (await badResp({ cert: { p12, password: 'wrong', label: 'client.p12' } })) === 'cert')
check('CA でないファイルは断る', (await badResp({ ca: { pem: 'not a pem', label: 'x.pem' } })) === 'ca')
r = await ui('PUT', '/api/apis/resp', { baseUrl: 'https://r.example', methods: ['GET'], auth: 'none', cert: { p12, password: 'test', label: 'client.p12' }, ca: { pem: caPem, label: 'ca.crt' } })
check('証明書と CA を保存（名前だけを返す）', r.status === 200 && r.json.cert?.label === 'client.p12' && r.json.ca?.label === 'ca.crt' && !JSON.stringify(r.json).includes(p12.slice(0, 40)) && !JSON.stringify(r.json).includes('"test"'), r.json)
r = await ui('PUT', '/api/apis/resp', { baseUrl: 'https://r.example', methods: ['GET'], auth: 'none' })
check('証明書の項目を送らなければ今のまま', r.json.cert?.label === 'client.p12' && r.json.ca?.label === 'ca.crt', r.json)

check('Basic 認証：ユーザー名が無いと断る', (await ui('PUT', '/api/apis/basic2', { baseUrl: 'https://basic.example', methods: ['GET'], auth: 'basic', password: 'x' })).json?.error === 'user')

// スマホの口
const hello = await phone('GET', '/_hello')
check('/_hello に app（前の名前のまま）・bridge・id・name', hello.json?.app === 'keyport-setup' && hello.json.bridge === 'glassport-pc-bridge' && hello.json.id === st.pc.id, hello.json)
check('証明書の公開鍵の SHA-256 が画面の値と同じ', hello.pin === st.pc.pin, [hello.pin, st.pc.pin])
check('証明書は自分の鍵で署名されている', hello.cert.verify(hello.cert.publicKey))
check('証明書に localhost と PC の住所が入る', /DNS:localhost/.test(hello.cert.subjectAltName || '') && st.pc.addresses.every((ip) => hello.cert.subjectAltName.includes('IP Address:' + ip)), hello.cert.subjectAltName)
check('番号が無いと連携できない', (await phone('POST', '/_pair', { code: '000000', phoneKey: pairKeys('x25519').spki, addon: 'glassport' })).json?.error === 'no code')
{
  const c = (await ui('POST', '/api/pairing', {})).json.code
  check('前のアドオンごとの連携（tapeport）は受けない', (await phone('POST', '/_pair', { code: c, curve: 'x25519', phoneKey: pairKeys('x25519').spki, addon: 'tapeport' })).json?.error === 'update glassport')
  check('addon の無い連携（前の KeyPort）も受けない', (await phone('POST', '/_pair', { code: c, curve: 'x25519', phoneKey: pairKeys('x25519').spki })).json?.error === 'update glassport')
}

const sha = (b) => crypto.createHash('sha256').update(b).digest('hex')
const q = (o) => new URLSearchParams(o).toString()
const signer = (key, dev) => {
  const recKey = crypto.createHmac('sha256', key).update('glassport-rec/1').digest()
  return (kind, name, a = '', b = '', c = '', time = Date.now(), k = recKey) => ({
    'X-Rec-Time': String(time), 'X-Rec-Sig': crypto.createHmac('sha256', k).update([kind, dev, name, a, b, c, String(time)].join('\n')).digest('hex') })
}
/** 待ち受け（本体の GlassPort の代わり） */
const poll = (dev, sig, body) => {
  const b = Buffer.from(JSON.stringify(body))
  return phoneRaw('POST', `/_link/poll?${q({ device: dev })}`, b, sig('poll', '', sha(b)))
}

const devs = []
for (const curve of ['x25519', 'p256']) {
  const code = (await ui('POST', '/api/pairing', {})).json.code
  check(`${curve}：番号は 6 桁`, /^[0-9]{6}$/.test(code), code)
  const wrong = code === '000000' ? '000001' : '000000'
  r = await phone('POST', '/_pair', { code: wrong, curve, phoneKey: pairKeys(curve).spki, phoneName: 'Test', addon: 'glassport' })
  check(`${curve}：番号が違うと 403 と残りの回数`, r.status === 403 && r.json.left === 4, r.json)
  const kp = pairKeys(curve)
  r = await phone('POST', '/_pair', { code, curve, phoneKey: kp.spki, phoneName: `Pixel ${curve}`, addon: 'glassport' })
  check(`${curve}：連携できる`, r.status === 200 && r.json.deviceId && r.json.curve === curve, r.json)
  const key = derive(kp.privateKey, r.json.pcKey, code, hello.pin)
  const dev = r.json.deviceId
  const sig = signer(key, dev)
  devs.push({ dev, key, sig })
  check(`${curve}：番号は 1 回だけ`, (await phone('POST', '/_pair', { code, curve, phoneKey: kp.spki, addon: 'glassport' })).json?.error === 'no code')
  check(`${curve}：署名の無い待ち受けは断る（401）`, (await phoneRaw('POST', `/_link/poll?${q({ device: dev })}`, Buffer.from('{}'))).status === 401)
  r = await poll(dev, sig, { pending: [], receivers: { 'private.relay': ['apis'] }, revs: {} })
  check(`${curve}：KeyPort が受け取れるなら、待ち受けの返事で登録 API が届く`, r.status === 200 && r.json.deliver?.length === 1 && r.json.deliver[0].addon === 'private.relay' && r.json.deliver[0].kind === 'apis', r.json)
  const d0 = r.json.deliver[0]
  const body = open(key, dev, d0)
  const got = Object.fromEntries(body.apis.map((a) => [a.id, a]))
  check(`${curve}：受け取った中身を開ける（登録 API とトークン）`, got.answer.secret === 'tok-setup-1' && got.answer.methods.join() === 'GET,PUT', body)
  check(`${curve}：API キーの値も届く（ヘッダーとクエリ）`, JSON.stringify(got.keys.keys) === JSON.stringify([{ in: 'header', name: 'x-api-key', value: 'hv-1' }, { in: 'query', name: 'appid', value: 'qv-2' }]), got.keys)
  check(`${curve}：Basic 認証はユーザー名とパスワードが届く`, got.basic.authName === 'me@example.com' && got.basic.secret === 'pw-3', got.basic)
  check(`${curve}：応答の値・返すヘッダー・証明書もスマホに届く`, got.resp.readSec === 60 && got.resp.maxMb === 20 && got.resp.cacheSec === 0 && got.resp.returnHeaders.join() === 'ETag,X-RateLimit-*' &&
    got.resp.certP12 === p12 && got.resp.certPassword === 'test' && got.resp.caPem === caPem, Object.keys(got.resp))
  check(`${curve}：送る中身にトークンの平文が無い`, !JSON.stringify(r.json).includes('tok-setup-1'))
  let opened = true
  try { open(crypto.randomBytes(32), dev, d0) } catch { opened = false }
  check(`${curve}：ほかの鍵では開けない`, !opened)
  const t0 = Date.now()
  r = await poll(dev, sig, { pending: [], receivers: { 'private.relay': ['apis'] }, revs: { 'private.relay/apis': d0.rev } })
  check(`${curve}：同じ版なら、待ってから空で返る`, r.status === 200 && r.json.deliver.length === 0 && r.json.upload.length === 0 && Date.now() - t0 >= 900, [r.json, Date.now() - t0])
  check(`${curve}：KeyPort が受け取れないスマホには届けない`, (await poll(dev, sig, { pending: [], receivers: {}, revs: {} })).json?.deliver?.length === 0)
  r = await poll(dev, sig, { pending: [], receivers: { keyport: ['apis'] }, revs: {} })
  check(`${curve}：公式の KeyPort（keyport）にも届く`, r.json?.deliver?.length === 1 && r.json.deliver[0].addon === 'keyport' && open(key, dev, r.json.deliver[0]).apis.length > 0, r.json)
  r = await poll(dev, sig, { pending: [], receivers: { keyport: ['apis'], 'private.relay': ['apis'] }, revs: { 'private.relay/apis': d0.rev } })
  check(`${curve}：2 つの KeyPort を並べて入れたときは、版の古いほうにだけ届く`, r.json?.deliver?.length === 1 && r.json.deliver[0].addon === 'keyport', r.json)
  r = await poll(dev, sig, { pending: [], receivers: { keyport: ['apis'], 'private.relay': ['apis'] }, revs: {} })
  check(`${curve}：2 つとも古ければ両方に届く`, r.json?.deliver?.map((x) => x.addon).sort().join() === 'keyport,private.relay', r.json)
  await poll(dev, sig, { pending: [], receivers: {}, revs: {} }) // 下の試験のため、KeyPort が受け取れないスマホに戻す
}

// 5 回間違えると番号は無効
const code5 = (await ui('POST', '/api/pairing', {})).json.code
const bad = code5 === '111111' ? '222222' : '111111'
for (let i = 0; i < 5; i++) await phone('POST', '/_pair', { code: bad, phoneKey: pairKeys('x25519').spki, addon: 'glassport' })
check('5 回間違えると番号は無効', (await phone('POST', '/_pair', { code: code5, phoneKey: pairKeys('x25519').spki, addon: 'glassport' })).json?.error === 'no code')

st = (await ui('GET', '/api/state')).json
check('GET /api/phones に連携したスマホ（鍵は出さない）', (await ui('GET', '/api/phones')).json.length === 2 && !JSON.stringify((await ui('GET', '/api/phones')).json).includes('"key"'))
check('スマホは 1 台 1 行（名前・最後にやり取りした日時・アドオンごとの様子）', st.devices.length === 2 && st.devices[0].name === 'Pixel x25519' && st.devices[0].lastSeen > 0 && 'tapeport' in st.devices[0] && st.devices[0].keyport.receives === false, st.devices)
{
  // 待ち受けているあいだに登録 API を直すと、すぐ届く
  const { dev, sig } = devs[1]
  const before = st.rev
  const held = poll(dev, sig, { pending: [], receivers: { 'private.relay': ['apis'] }, revs: { 'private.relay/apis': before } })
  await new Promise((res) => setTimeout(res, 300))
  const t0 = Date.now()
  await ui('PUT', '/api/apis/answer', { label: '答えを書く', baseUrl: 'https://api.example/x', methods: ['GET'], auth: 'none' })
  r = await held
  check('登録 API を直すと、待ち受けているスマホにすぐ届く（版が上がる）', r.json?.deliver?.[0]?.rev === before + 1 && Date.now() - t0 < 800, [r.json, Date.now() - t0])
  check('登録 API に追加した日時', (await ui('GET', '/api/apis/answer')).json.created > 0)
}
check('連携を解除できる', (await ui('DELETE', '/api/phones/' + devs[0].dev)).json?.unpaired === devs[0].dev)
check('解除したスマホの待ち受けは 404（unknown device）', (await poll(devs[0].dev, devs[0].sig, { pending: [] })).json?.error === 'unknown device')
await ui('DELETE', '/api/apis/answer')
r = await ui('PUT', '/api/apis/resp', { baseUrl: 'https://r.example', methods: ['GET'], auth: 'none', cert: null, ca: null })
check('証明書と CA は null で外せる', r.json.cert === null && r.json.ca === null, r.json)
for (const id of ['keys', 'basic', 'resp']) await ui('DELETE', '/api/apis/' + id)
check('登録 API を消せる', (await ui('GET', '/api/state')).json.apis.length === 0)

// ── 録音の取得（TapePort） ──
const { dev: tdev, sig } = devs[1]
const T = 'private.tapeport'
const NAME = '20261128-101500.opus'
const audio = crypto.randomBytes(9 * 1024 * 1024 + 123) // 4MB・4MB・残り
const CH = 4 * 1024 * 1024
const status = (name = NAME, dev = tdev, h = sig('status', `${T}/${name}`)) => phoneRaw('GET', `/_rec/status?${q({ device: dev, addon: T, name })}`, null, h)
const upload = (off, body, h = sig('upload', `${T}/${NAME}`, String(off), String(body.length), sha(body)), name = NAME) =>
  phoneRaw('POST', `/_rec/upload?${q({ device: tdev, addon: T, name, offset: off })}`, body, h)
const done = (s, size = audio.length, name = NAME) => phoneRaw('POST', `/_rec/done?${q({ device: tdev, addon: T, name, size, sha256: s })}`, Buffer.alloc(0), sig('done', `${T}/${name}`, String(size), s))

check('知らないスマホは送れない（404）', (await status(NAME, 'nobody')).status === 404)
check('署名が無いと断る（401）', (await status(NAME, tdev, {})).status === 401)
check('アドオンの名前を署名に入れないと断る（401）', (await status(NAME, tdev, sig('status', NAME))).status === 401)
{
  const NEW = 'tapeport'
  const res = await phoneRaw('GET', `/_rec/status?${q({ device: tdev, addon: NEW, name: NAME })}`, null, sig('status', `${NEW}/${NAME}`))
  check('公式の TapePort（tapeport）の録音も受ける', res.status === 200 && res.json?.offset === 0, res)
  const cross = await phoneRaw('GET', `/_rec/status?${q({ device: tdev, addon: NEW, name: NAME })}`, null, sig('status', `${T}/${NAME}`))
  check('署名のアドオンの名前と違うと断る（401）', cross.status === 401, cross)
}
check('TapePort 以外のアドオンは断る（400）', (await phoneRaw('GET', `/_rec/status?${q({ device: tdev, addon: 'other', name: NAME })}`, null, sig('status', `other/${NAME}`))).status === 400)
check('はじめは位置 0', (await status()).json?.offset === 0)
check('ファイル名に .. や / は使えない（400）', (await status('../x.opus')).status === 400)
check('ファイル名は .opus か .json だけ（400）', (await status('a.exe')).status === 400)

// 未取得の一覧と［取得］：自動の取得をオフにして、待ち受けに未取得を添える
check('自動の取得は既定でオン', (await ui('GET', '/api/settings')).json.autoFetch === true)
check('自動の取得をオフにできる', (await ui('PUT', '/api/settings', { autoFetch: false })).json?.autoFetch === false)
const pend = { pending: [{ addon: T, name: NAME, size: audio.length }, { addon: T, name: '20261128-101500.json', size: 40 }], receivers: {}, revs: {} }
let held = poll(tdev, sig, pend)
await new Promise((res) => setTimeout(res, 300))
r = await ui('GET', '/api/v1/tapeport/pending')
check('API：スマホに未取得の一覧（同じ Wi‑Fi にいる）', r.json.online === true && r.json.items.length === 2 && r.json.items[0].name === NAME, r.json)
check('画面のまとめにも未取得', (await ui('GET', '/api/state')).json.pending.length === 2)
const t1 = Date.now()
r = await fetch(UI + '/api/v1/tapeport/fetch', { method: 'POST' })
check('API：［取得］を頼む（202）', r.status === 202, r.status)
r = await held
check('［取得］で、待ち受けの返事に「送って」が来る', r.json?.upload?.length === 2 && r.json.upload[0].name === NAME && Date.now() - t1 < 800, r.json)
r = await upload(0, audio.subarray(0, CH))
check('1 つ目（4MB）を受け取る', r.status === 200 && r.json.offset === CH, r.json)
{
  const big = Buffer.alloc(CH + 1)
  const res = await upload(CH, big)
  check('4MB を超える 1 回分は断る（413 か、切られる）', res.status === 413 || res.status === 0, res)
}
const c1 = audio.subarray(CH, 2 * CH)
check('署名が違うと断る（401）', (await upload(CH, c1, sig('upload', `${T}/${NAME}`, String(CH), String(c1.length), sha(c1), Date.now(), crypto.randomBytes(32)))).status === 401)
check('中身を差し替えると断る（署名は元の中身の SHA-256）', (await upload(CH, Buffer.from(c1).fill(7, 0, 10), sig('upload', `${T}/${NAME}`, String(CH), String(c1.length), sha(c1)))).status === 401)
check('時刻が 6 分前だと断る（401 clock）', (await upload(CH, c1, sig('upload', `${T}/${NAME}`, String(CH), String(c1.length), sha(c1), Date.now() - 6 * 60 * 1000))).json?.error === 'clock')
check('同じ署名を別の位置に使い回せない（401）', (await upload(2 * CH, c1, sig('upload', `${T}/${NAME}`, String(CH), String(c1.length), sha(c1)))).status === 401)
check('届いている位置より先は断る（409、届いている位置を返す）', (await upload(2 * CH, audio.subarray(2 * CH))).json?.offset === CH)
r = await upload(CH, c1.subarray(0, 1000000))
check('途中まで届いた', r.json?.offset === CH + 1000000, r.json)
check('続きの位置を聞ける', (await status()).json?.offset === CH + 1000000)
r = await upload(CH, c1)
check('送り直し（前の位置から）を受け取る', r.json?.offset === 2 * CH, r.json)
r = await upload(2 * CH, audio.subarray(2 * CH))
check('最後まで受け取る', r.json?.offset === audio.length, r.json)
check('大きさが合わないうちは受け取らない（409）', (await done(sha(audio), audio.length + 1)).status === 409)
check('SHA-256 が違えば受け取らない（422）', (await done(sha(Buffer.from('x')))).status === 422)
const settings = (await ui('GET', '/api/settings')).json
const day = path.join(settings.recordingsDir, '2026-11-28')
check('SHA-256 が違ったファイルは保存先に置かない', !fs.existsSync(path.join(day, NAME)))
check('違ったら、はじめから送り直す（位置 0）', (await status()).json?.offset === 0)
for (let off = 0; off < audio.length; off += CH) await upload(off, audio.subarray(off, off + CH))
r = await done(sha(audio))
check('全部送って SHA-256 が合えば受け取る', r.status === 200 && r.json.received === true, r.json)
check('保存先の日付のフォルダに置く（中身が同じ）', fs.existsSync(path.join(day, NAME)) && sha(fs.readFileSync(path.join(day, NAME))) === sha(audio))
check('受け取ったあとは status が received', (await status()).json?.received === true)
check('同じ done をもう一度送っても受け取った（重ねて置かない）', (await done(sha(audio))).json?.received === true && fs.readdirSync(day).length === 1)
check('受け取った分は未取得から消える（残り 1）', (await ui('GET', '/api/v1/tapeport/pending')).json.items.length === 1)
const MNAME = '20261128-101500.json'
const meta = Buffer.from(JSON.stringify({ id: '20261128-101500', seconds: 10, startedAtMs: 1795000000000 }))
// 取り終えるまで待つ取得：記録（.json）を送ると返る
const waiting = fetch(UI + '/api/v1/tapeport/fetch?wait=1', { method: 'POST' })
await new Promise((res) => setTimeout(res, 300))
await upload(0, meta, sig('upload', `${T}/${MNAME}`, '0', String(meta.length), sha(meta)), MNAME)
check('横の .json も受け取る', (await done(sha(meta), meta.length, MNAME)).json?.received === true && fs.existsSync(path.join(day, MNAME)))
r = await waiting
check('API：wait=1 の取得は、未取得が無くなると返る', r.status === 200 && (await r.json()).pending === 0, r.status)
{
  const sendJson = async (obj) => {
    const b = Buffer.from(JSON.stringify(obj))
    const s0 = await phoneRaw('GET', `/_rec/status?${q({ device: tdev, addon: T, name: MNAME, sha256: sha(b) })}`, null, sig('status', `${T}/${MNAME}`, sha(b)))
    if (s0.json?.received) return s0
    await upload(0, b, sig('upload', `${T}/${MNAME}`, '0', String(b.length), sha(b)), MNAME)
    return done(sha(b), b.length, MNAME)
  }
  r = await sendJson({ id: '20261128-101500', seconds: 10, name: '会議: A/B?', star: true })
  check('名前つきの .json を送り直して受け取る', r.json?.received === true, r.json)
  const files = fs.readdirSync(day).sort()
  check('名前で .opus と .json の名前が変わる（使えない文字は _）', files.join('|') === '20261128-101500 会議_ A_B_.json|20261128-101500 会議_ A_B_.opus', files)
  r = await sendJson({ id: '20261128-101500', seconds: 10, name: '打ち合わせ', star: false })
  check('名前を変えるとファイル名も変わる（前の名前のファイルは残らない）', fs.readdirSync(day).sort().join('|') === '20261128-101500 打ち合わせ.json|20261128-101500 打ち合わせ.opus', fs.readdirSync(day))
}
// 届いた録音の API：1 つの録音を 1 行、音と記録
r = await ui('GET', '/api/v1/tapeport/recordings')
check('API：届いた録音は 1 つの録音を 1 行（名前・長さ・大きさ・届いた日時・音と記録）', r.json.length === 1 && r.json[0].id === '20261128-101500' && r.json[0].name === '打ち合わせ' &&
  r.json[0].seconds === 10 && r.json[0].size === audio.length && r.json[0].receivedAt > 0 && r.json[0].audio && r.json[0].meta, r.json)
let a = await fetch(UI + '/api/v1/tapeport/recordings/20261128-101500/audio')
check('API：音を取れる（audio/ogg、中身が同じ）', a.status === 200 && a.headers.get('content-type') === 'audio/ogg' && sha(Buffer.from(await a.arrayBuffer())) === sha(audio))
a = await fetch(UI + '/api/v1/tapeport/recordings/20261128-101500/audio', { headers: { Range: 'bytes=0-99' } })
check('API：音の Range は 206', a.status === 206 && a.headers.get('content-range') === `bytes 0-99/${audio.length}` && (await a.arrayBuffer()).byteLength === 100)
a = await fetch(UI + '/api/v1/tapeport/recordings/20261128-101500/meta')
check('API：記録（.json）を取れる', a.status === 200 && (await a.json()).name === '打ち合わせ')
check('API：知らない録音は 404', (await fetch(UI + '/api/v1/tapeport/recordings/20200101-000000/audio')).status === 404)
check('API：Host が違うと断る', await new Promise((resolve) => {
  const u = new URL(UI + '/api/v1/tapeport/recordings')
  http.get({ host: u.hostname, port: u.port, path: u.pathname, headers: { Host: 'evil.example:8780' } }, (res) => { res.resume(); resolve(res.statusCode === 403) })
}))
check('API：ほかのページ（Origin が違う）からの取得は断る（403）', (await fetch(UI + '/api/v1/tapeport/fetch', { method: 'POST', headers: { Origin: 'https://evil.example' } })).status === 403)
// 自動の取得：オンなら、未取得を添えた待ち受けにすぐ「送って」
check('自動の取得をオンに戻す', (await ui('PUT', '/api/settings', { autoFetch: true })).json?.autoFetch === true)
r = await poll(tdev, sig, { pending: [{ addon: T, name: '20261128-111111.opus', size: 10 }], receivers: {}, revs: {} })
check('自動の取得がオンなら、未取得があればすぐ「送って」', r.json?.upload?.[0]?.name === '20261128-111111.opus', r.json)
await poll(tdev, sig, { pending: [], receivers: {}, revs: {} }) // 未取得なし（25 秒の待ちは test の環境で短くしてある）
check('保存先は絶対パスだけ（400）', (await ui('PUT', '/api/settings', { recordingsDir: 'relative/dir' })).status === 400)
fs.writeFileSync(path.join(path.dirname(settings.recordingsDir), 'a-file'), 'x')
check('書けない場所は断る（400 notWritable）', (await ui('PUT', '/api/settings', { recordingsDir: path.join(path.dirname(settings.recordingsDir), 'a-file', 'sub') })).json?.error === 'notWritable')
const newDir = path.join(path.dirname(settings.recordingsDir), 'rec2')
check('保存先を変えられる', (await ui('PUT', '/api/settings', { recordingsDir: newDir })).json?.recordingsDir === newDir)
await ui('PUT', '/api/settings', { recordingsDir: settings.recordingsDir })
check('前の録音は動かさない（前の保存先に残る）', fs.existsSync(path.join(day, '20261128-101500 打ち合わせ.opus')))
r = await phoneRaw('POST', `/_link/unpair?${q({ device: tdev })}`, Buffer.alloc(0), sig('unpair', ''))
check('スマホから連携を解除できる（署名つき）', r.json?.unpaired === true, r.json)
check('解除したスマホは送れない（404）', (await status()).status === 404)

// ── コマンド（pc-bridge.mjs） ──
const run = (args, input, env = {}) => {
  const r = spawnSync(process.execPath, [CLI, ...args], { input: input ?? '', env: { ...process.env, GLASSPORT_BRIDGE_URL: UI, ...env }, encoding: 'utf8' })
  let json = null
  try { json = JSON.parse(r.stdout) } catch {}
  return { code: r.status, json, out: r.stdout }
}
let c = run(['add', 'cli-api', '--label', 'コマンドで作った', '--url', 'https://cli.example/api', '--methods', 'get,put', '--auth', 'bearer', '--token-stdin'], 'tok-cli-1\n')
check('コマンド：add で作れる（トークンは標準入力）', c.code === 0 && c.json.id === 'cli-api' && c.json.hasSecret && c.json.methods.join() === 'GET,PUT', c)
check('コマンド：結果にトークンが出ない', !c.out.includes('tok-cli-1'))
check('コマンド：同じ呼び出し名の add は失敗（dupId）', run(['add', 'cli-api', '--url', 'https://x.example']).json?.error === 'dupId')
check('コマンド：--token は使えない（標準入力だけ）', run(['add', 'cli-2', '--url', 'https://x.example', '--auth', 'bearer', '--token', 'abc']).json?.error === 'use --secret-stdin')
c = run(['set', 'cli-api', '--description', '説明を足した'])
check('コマンド：set は指定しない項目を今のまま（トークンも）', c.code === 0 && c.json.description === '説明を足した' && c.json.label === 'コマンドで作った' && c.json.hasSecret, c.json)
check('コマンド：list', run(['list']).json?.some((a) => a.id === 'cli-api'))
c = run(['add', 'cli-key', '--url', 'https://k.example', '--auth', 'apikey', '--key', 'header:x-api-key', '--key', 'query:key', '--secret-stdin'], 'v-head\nv-query\n')
check('コマンド：API キーを 2 つ（値は標準入力に 1 行ずつ）', c.code === 0 && c.json.keys?.length === 2 && c.json.keys[1].in === 'query' && c.json.hasSecret && !c.out.includes('v-head'), c.json)
check('コマンド：--key の形が違うと失敗', run(['add', 'cli-key2', '--url', 'https://k.example', '--auth', 'apikey', '--key', 'cookie:x']).json?.error === 'bad --key')
c = run(['add', 'cli-basic', '--url', 'https://b.example', '--auth', 'basic', '--user', 'me', '--secret-stdin'], 'pw\n')
check('コマンド：Basic 認証（ユーザー名と、パスワードは標準入力）', c.code === 0 && c.json.user === 'me' && c.json.hasSecret, c.json)
check('コマンド：--password は使えない（標準入力だけ）', run(['add', 'cli-b2', '--url', 'https://b.example', '--auth', 'basic', '--user', 'me', '--password', 'x']).json?.error === 'use --secret-stdin')
run(['remove', 'cli-key']); run(['remove', 'cli-basic'])
c = run(['add', 'cli-hdr', '--url', 'https://h.example', '--header', 'Notion-Version: 2026-03-11', '--header', 'X-Two: 2', '--pass-header', 'X-Trace-*'])
check('コマンド：--header と --pass-header', c.code === 0 && c.json.headers.length === 2 && c.json.headers[0].value === '2026-03-11' && c.json.passHeaders.join() === 'X-Trace-*', c.json)
c = run(['set', 'cli-hdr', '--header', ''])
check('コマンド：--header "" で付けるヘッダーを全部外す', c.code === 0 && c.json.headers.length === 0 && c.json.passHeaders.length === 1, c.json)
check('コマンド：--header の形が違うと失敗', run(['set', 'cli-hdr', '--header', 'NoColon']).json?.error === 'bad --header')
run(['remove', 'cli-hdr'])
c = run(['add', 'cli-resp', '--url', 'https://h.example', '--return-header', 'ETag', '--read-timeout', '60', '--max-mb', '10', '--cache-sec', '0',
  '--cert', path.join(PKI, 'client.p12'), '--ca', path.join(PKI, 'ca.crt'), '--secret-stdin'], 'test\n')
check('コマンド：返すヘッダー・応答の値・証明書（パスワードは標準入力）', c.code === 0 && c.json.returnHeaders.join() === 'ETag' && c.json.readSec === 60 && c.json.maxMb === 10 && c.json.cacheSec === 0 && c.json.cert?.label === 'client.p12' && c.json.ca?.label === 'ca.crt', c.json)
check('コマンド：範囲の外の値は失敗', run(['set', 'cli-resp', '--max-mb', '25']).json?.error === 'maxMb')
c = run(['set', 'cli-resp', '--no-cert', '--no-ca'])
check('コマンド：--no-cert と --no-ca で外す', c.code === 0 && c.json.cert === null && c.json.ca === null, c.json)
run(['remove', 'cli-resp'])
check('コマンド：show', run(['show', 'cli-api']).json?.baseUrl === 'https://cli.example/api')
c = run(['set', 'cli-api', '--rename', 'cli-renamed'])
check('コマンド：--rename で呼び出し名を変えられる', c.json?.id === 'cli-renamed' && run(['show', 'cli-api']).json?.error === 'unknown api', c.json)
check('コマンド：pair で 6 桁', /^[0-9]{6}$/.test(run(['pair']).json?.code || ''))
check('コマンド：phones', Array.isArray(run(['phones']).json))
check('コマンド：pc', /^[0-9A-F]{64}$/.test(run(['pc']).json?.pin || ''))
c = run(['remove', 'cli-renamed'])
check('コマンド：remove', c.code === 0 && run(['show', 'cli-renamed']).code === 1)
c = run(['list'], '', { GLASSPORT_BRIDGE_URL: 'http://127.0.0.1:9' })
check('コマンド：PC ブリッジが動いていなければ not running（終了コード 1）', c.code === 1 && c.json?.error === 'not running', c)

// 停止の口：POST だけ、ほかのページからは呼べない（実際に止めるのは test/launch.mjs）
check('停止の口は POST だけ（GET は 405）', (await ui('GET', '/api/stop')).status === 405)
check('停止の口はほかのページから呼べない（403）', (await ui('POST', '/api/stop', {}, { 'Content-Type': 'application/json', Origin: 'https://evil.example' })).status === 403)
check('停止の口は JSON の本文だけ（415）', (await fetch(UI + '/api/stop', { method: 'POST', headers: { 'Content-Type': 'text/plain' }, body: 'x' })).status === 415)

console.log(`== 結果：PASS ${pass} / FAIL ${fail}`)
process.exit(fail ? 1 : 0)
