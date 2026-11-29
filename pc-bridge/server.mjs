// GlassPort PC ブリッジ（前の名前 KeyPort Setup）：同じ Wi‑Fi のスマホの GlassPort と PC をつなぐ小さなサーバー。追加の依存なし。
// スマホとの連携は GlassPort 本体の「PC 連携」で 1 台 1 回（アドオンごとには連携しない）。
//   - KeyPort：PC で作った登録 API をスマホへ渡す
//   - TapePort：スマホの録音を PC の保存先のフォルダに取得する
//
// スマホの GlassPort は 127.0.0.1 でだけ待つので、PC からは呼べない。同じ Wi‑Fi のあいだ、スマホが待ち受けの接続
//   POST /_link/poll?device=<id>  署名 poll・a=本文の SHA-256  本文 {"pending":[{"addon","name","size"}],"receivers":{"<アドオン>":["apis"]},"revs":{"<アドオン>/<種類>":版}}
// を張り続け、PC は 25 秒まで待って {"pcName","upload":[{"addon","name"}],"deliver":[{"addon","kind","rev","iv","data"}]} を返す。
// upload は［取得］・自動の取得・API の取得のとき、deliver は登録 API の版が変わったとき。
//   POST /_link/unpair?device=<id> 署名 unpair  スマホで連携を解除した
// ファイルの送りは下の /_rec/…（addon を付け、署名の name は「<addon>/<name>」）。
//
//   PC の画面   http://localhost:8780/   （127.0.0.1 だけで待つ）
//   スマホの口  https://<PC の LAN の住所>:8781/  の次の口だけ（証明書は PC で作った自分専用のもの。
//               アドオンは組むときに証明書の公開鍵の SHA-256 を覚え、以後はそれだけを信じる）
//     GET  /_hello                     -> {"app":"keyport-setup","bridge":"glassport-pc-bridge","id","name"}
//          （app は前の名前のまま。いまの KeyPort はこの値で PC を探す）
//     POST /_pair  {"code","curve","phoneKey","phoneName","addon"} -> {"pcKey","curve","deviceId","pcId","pcName"}
//          鍵は SPKI（DER、base64url）。curve は x25519（古い Android は p256）。両方の鍵から共通の鍵を作る
//          （HKDF-SHA256、salt は番号、info は "keyport-setup/1" と証明書の公開鍵の SHA-256）。
//          addon は keyport（無いとき）か tapeport。番号は 5 分で切れ、5 回間違えると無効。アドオンごとに組む。
//     GET  /_sync?device=<id>&rev=<持っている版>（KeyPort だけ）-> 変わっていなければ 304、変わっていれば {"rev","iv","data"}
//          （中身は AES-256-GCM、AAD は deviceId）
//     録音の受け取り（TapePort だけ）。頭に X-Rec-Time（ミリ秒）と X-Rec-Sig（下の署名）を付ける。時刻は前後 5 分まで。
//       署名 = hex(HMAC-SHA256(録音用の鍵, "<種類>\n<device>\n<name>\n<a>\n<b>\n<c>\n<時刻>"))、録音用の鍵 = HMAC-SHA256(共通の鍵, "glassport-rec/1")
//     GET  /_rec/status?device&name[&sha256]        署名 status・a=sha256（無ければ空）b c は空 -> {"offset","received"}
//          sha256 を渡すと、同じ名前を受け取り済みでも中身が違えば received:false（.json の送り直し）
//     POST /_rec/upload?device&name&offset（本文は 4MB まで） 署名 upload・a=offset b=本文の大きさ c=本文の SHA-256 -> {"offset"}
//     POST /_rec/done?device&name&size&sha256      署名 done・a=size b=sha256 c は空 -> 照合が合えば {"received":true}
//          ファイル名は英数字・- _ と .opus か .json。受け取りのフォルダの <日付>\ に置く。
//          .json に name（録音の名前）があれば、同じ録音の .opus と .json を「<yyyyMMdd-HHmmss> <name>.opus」の形に付け直す。
//          .json の送り直しは前の .json を置き換え、名前が変わっていればファイル名も変える。
//
// 保存：Windows では DPAPI（その Windows のユーザーだけが戻せる暗号化）でファイルにする。
// ほかの OS（試験）では GLASSPORT_BRIDGE_PLAIN=1 のときだけ、暗号化しない JSON に置く。
// 置き場所は GLASSPORT_BRIDGE_DATA（既定は Windows なら %LOCALAPPDATA%\GlassPortBridge、ほかは ~/.glassport-bridge）。
// 前の置き場所（%LOCALAPPDATA%\KeyPortSetup、~/.keyport-setup）に保存があれば、最初の起動で新しい置き場所へ移す。
// 環境変数は前の名前（KEYPORT_SETUP_…）も受ける。

import http from 'node:http'
import https from 'node:https'
import crypto from 'node:crypto'
import tls from 'node:tls'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
/** この PC ブリッジの版（package.json） */
const VERSION = (() => { try { return JSON.parse(fs.readFileSync(path.join(HERE, 'package.json'), 'utf8')).version } catch { return '0' } })()
const env = (name) => process.env['GLASSPORT_BRIDGE_' + name] ?? process.env['KEYPORT_SETUP_' + name]
const UI_PORT = Number(env('UI_PORT') || 8780)
const PHONE_PORT = Number(env('PHONE_PORT') || 8781)
const WIN = process.platform === 'win32'
const PLAIN = env('PLAIN') === '1'
const TEST = env('TEST') === '1'
const LOCAL = WIN ? (process.env.LOCALAPPDATA || os.homedir()) : os.homedir()
const DATA_DIR = env('DATA') || path.join(LOCAL, WIN ? 'GlassPortBridge' : '.glassport-bridge')
const OLD_DATA_DIR = env('DATA') ? null : path.join(LOCAL, WIN ? 'KeyPortSetup' : '.keyport-setup')
const STATE_NAME = WIN && !PLAIN ? 'state.dpapi' : 'state.json'
const STATE_FILE = path.join(DATA_DIR, STATE_NAME)
const INCOMING_DIR = path.join(DATA_DIR, 'incoming')
// 連携は GlassPort 本体で 1 台 1 回（前のアドオンごとの連携 keyport・tapeport は使わない）
const ADDONS = ['glassport']
// アドオンの id：公式の id と前の非公開の id の両方を受ける（移るあいだ両方を入れておけるように）
const TAPEPORTS = ['tapeport', 'private.tapeport']
const KEYPORTS = ['keyport', 'private.relay']
const isTape = (addon) => TAPEPORTS.includes(addon)
/** このスマホで登録 API を受け取れる KeyPort の id */
const keyportsOf = (d) => KEYPORTS.filter((k) => d.receivers?.[k]?.includes('apis'))
const POLL_HOLD_MS = Number(env('POLL_HOLD_MS') || 25_000)
// 最後の待ち受けからこの時間のうちは「同じ Wi‑Fi にいる」とみなす
const ONLINE_MS = POLL_HOLD_MS + 15_000
// 録音の受け取り
const REC_CHUNK_MAX = 4 * 1024 * 1024
const REC_FILE_MAX = 2 * 1024 * 1024 * 1024
const REC_CLOCK_MS = 5 * 60 * 1000
const REC_NAME = /^[A-Za-z0-9][A-Za-z0-9_-]{0,63}\.(opus|json)$/
const REC_KEEP = 500
const REC_INFO = Buffer.from('glassport-rec/1')
// 録音の保存先の既定：Windows はドキュメントの下、ほかはホームの下（画面・REST・コマンドで変えられる）
const DEFAULT_RECORDINGS = env('RECORDINGS') ||
  (WIN ? path.join(os.homedir(), 'Documents', 'GlassPort', 'Recordings') : path.join(os.homedir(), 'GlassPort', 'Recordings'))

// ── ログ（<保存の場所>\logs\bridge.log。1MB で回し、3 つまで残す） ──────────
// 書くのは起動・停止・連携・録音の受け取り・誤りだけ。秘密・登録 API の値・録音の中身は書かない
const LOG_DIR = path.join(DATA_DIR, 'logs')
const LOG_FILE = path.join(LOG_DIR, 'bridge.log')
const LOG_MAX = 1024 * 1024
const LOG_KEEP = 3
function log(...parts) {
  const line = `${new Date().toISOString()} ${parts.join(' ')}`
  console.log(line)
  try {
    fs.mkdirSync(LOG_DIR, { recursive: true })
    if (fs.existsSync(LOG_FILE) && fs.statSync(LOG_FILE).size >= LOG_MAX) {
      for (let i = LOG_KEEP - 1; i >= 1; i--) {
        const from = i === 1 ? LOG_FILE : `${LOG_FILE}.${i - 1}`
        if (fs.existsSync(from)) fs.renameSync(from, `${LOG_FILE}.${i}`)
      }
    }
    fs.appendFileSync(LOG_FILE, line + '\n')
  } catch {}
}

const CODE_TTL_MS = 5 * 60 * 1000
const CODE_TRIES = 5
const ID_RULE = /^[a-z0-9][a-z0-9-]{0,39}$/
const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE']
// 認証の種類：なし・API キー（ヘッダーかクエリ、複数可）・Bearer トークン・Basic 認証
const AUTHS = ['none', 'apikey', 'bearer', 'basic']
const KEY_NAME = /^[A-Za-z0-9!#$%&'*+.^_`|~-]{1,64}$/
const MAX_KEYS = 8
const MAX_HEADERS = 8
const MAX_PASS = 16
// 付けるヘッダー・アプリから渡すヘッダーに使えない名前（認証・通信の下回り・KeyPort のキーが使うもの）
const RESERVED_HEADERS = ['authorization', 'host', 'content-length', 'connection', 'transfer-encoding', 'cookie', 'proxy-authorization']
// アプリに返せないヘッダー（クッキー・通信の下回り・CORS・KeyPort が付けるもの）
const RESERVED_RETURN = ['set-cookie', 'set-cookie2', 'content-length', 'transfer-encoding', 'connection', 'content-encoding', 'keep-alive',
  'access-control-allow-origin', 'access-control-allow-headers', 'access-control-allow-methods', 'access-control-expose-headers',
  'access-control-allow-credentials', 'x-relay-cache', 'x-relay-fetched-at', 'x-relay-error']
const MAX_RETURN = 16
// 応答を待つ時間・大きさの上限・キャッシュの秒数：[既定, 最小, 最大]
const LIMITS = { connectSec: [10, 1, 30], readSec: [15, 1, 120], maxMb: [5, 1, 20], cacheSec: [300, 0, 86400] }
const MAX_FILE = 256 * 1024
const RESERVED_PASS = [...RESERVED_HEADERS, 'x-relay-key', 'x-backend-token', 'origin', 'referer']
const INFO = Buffer.from('keyport-setup/1')

if (!WIN && !PLAIN) {
  log('GlassPort PC ブリッジ：Windows 以外では GLASSPORT_BRIDGE_PLAIN=1 を付けて起動してください（試験用。暗号化しません）')
  process.exit(2)
}

// 前の置き場所（KeyPort Setup）から移す：新しい置き場所に保存が無く、前の置き場所にあるときだけ。
// 写して読めることを確かめてから、前のファイルの名前を変える（同じ鍵が 2 か所に残らないように）
function moveOldState() {
  if (!OLD_DATA_DIR || fs.existsSync(STATE_FILE)) return
  const old = path.join(OLD_DATA_DIR, STATE_NAME)
  if (!fs.existsSync(old)) return
  fs.mkdirSync(DATA_DIR, { recursive: true })
  fs.copyFileSync(old, STATE_FILE)
  fs.renameSync(old, old + '.moved')
  log(`GlassPort PC ブリッジ：前の保存（${old}）を ${STATE_FILE} に移しました`)
}
moveOldState()

// ── 保存 ─────────────────────────────────────────────

function dpapi(mode, buf) {
  const ps = `Add-Type -AssemblyName System.Security
$in = [Convert]::FromBase64String([Console]::In.ReadToEnd())
$out = [Security.Cryptography.ProtectedData]::${mode}($in, $null, 'CurrentUser')
[Console]::Out.Write([Convert]::ToBase64String($out))`
  // windowsHide：窓の無い起動（起動用のファイル）から呼んだときに、PowerShell の窓を出さない
  const r = spawnSync('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', ps], { input: buf.toString('base64'), maxBuffer: 64 << 20, windowsHide: true })
  if (r.status !== 0) throw new Error('DPAPI failed: ' + String(r.stderr).slice(0, 200))
  return Buffer.from(String(r.stdout).trim(), 'base64')
}

function load() {
  try {
    const raw = fs.readFileSync(STATE_FILE)
    return JSON.parse((WIN && !PLAIN ? dpapi('Unprotect', raw) : raw).toString('utf8'))
  } catch (e) {
    if (e.code !== 'ENOENT') throw e
    return {
      pcId: crypto.randomBytes(8).toString('hex'),
      pcName: os.hostname(),
      rev: 1,
      apis: [],
      devices: [],
    }
  }
}

let state = migrate(load())

/** 前の種類を新しい形に移す：任意のヘッダー → API キー（ヘッダー 1 つ）、Cloudflare Access → API キー（ヘッダー 2 つ） */
function migrate(st) {
  let changed = false
  st.apis = st.apis.map((a) => {
    if (a.auth === 'header') {
      changed = true
      return { ...a, auth: 'apikey', authName: '', secret: '', keys: [{ in: 'header', name: a.authName, value: a.secret }] }
    }
    if (a.auth === 'cf-access') {
      changed = true
      return { ...a, auth: 'apikey', authName: '', secret: '', keys: [{ in: 'header', name: 'CF-Access-Client-Id', value: a.authName }, { in: 'header', name: 'CF-Access-Client-Secret', value: a.secret }] }
    }
    return { keys: [], ...a }
  })
  if (changed) { st.rev += 1; process.nextTick(save) }
  // 前のアドオンごとの連携（KeyPort Setup・TapePort）は使わない。消さずに oldDevices へ移す（スマホは本体の PC 連携でつなぎ直す）
  st.devices = st.devices.map((d) => ({ addon: 'keyport', ...d }))
  const old = st.devices.filter((d) => d.addon !== 'glassport')
  if (old.length) { st.oldDevices = [...(st.oldDevices || []), ...old]; st.devices = st.devices.filter((d) => d.addon === 'glassport'); process.nextTick(save) }
  st.received ??= []
  st.autoFetch ??= true
  for (const a of st.apis) a.created ??= 0
  return st
}

function save() {
  fs.mkdirSync(DATA_DIR, { recursive: true })
  const buf = Buffer.from(JSON.stringify(state), 'utf8')
  const tmp = STATE_FILE + '.tmp'
  fs.writeFileSync(tmp, WIN && !PLAIN ? dpapi('Protect', buf) : buf, { mode: 0o600 })
  fs.renameSync(tmp, STATE_FILE)
}

/**
 * フォルダを 1 段ずつ作る（mkdirSync の recursive は、作れない場所（/proc の下など）で戻らないことがあるため）。
 * 途中にファイルがある・書けないときは例外
 */
function makeDirs(dir) {
  const parts = []
  let d = path.resolve(dir)
  while (!fs.existsSync(d)) { parts.unshift(d); const up = path.dirname(d); if (up === d) break; d = up }
  if (!fs.statSync(d).isDirectory()) throw new Error('not a directory')
  for (const x of parts) fs.mkdirSync(x)
}

function bump() {
  state.rev += 1
  save()
  wakeAll() // 待ち受けているスマホに、新しい登録 API をすぐ渡す
}

// ── 番号（スマホに送る） ───────────────────────────────

let code = null // {code, expiresAt, tries}

function activeCode() {
  if (code && (Date.now() >= code.expiresAt || code.tries >= CODE_TRIES)) code = null
  return code
}

// ── 暗号 ─────────────────────────────────────────────

const b64u = (b) => Buffer.from(b).toString('base64url')

/** 鍵の組（X25519、古い Android のために ECDH の P-256 も）。公開鍵は SPKI（DER）でやり取りする */
function keyPair(curve) {
  const { publicKey, privateKey } = curve === 'p256'
    ? crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' })
    : crypto.generateKeyPairSync('x25519')
  return { privateKey, spki: publicKey.export({ format: 'der', type: 'spki' }) }
}

/**
 * 共通の鍵。HKDF の info に証明書の公開鍵の SHA-256 を入れる（間に別の証明書の相手が入ると、
 * スマホと PC で鍵が食い違い、中身を読めない）
 */
function sharedKey(privateKey, peerSpki, salt) {
  const pub = crypto.createPublicKey({ key: peerSpki, format: 'der', type: 'spki' })
  const secret = crypto.diffieHellman({ privateKey, publicKey: pub })
  const info = Buffer.concat([INFO, Buffer.from(pinOf(state.tlsKey))])
  return Buffer.from(crypto.hkdfSync('sha256', secret, Buffer.from(salt), info, 32))
}

// ── スマホの口の証明書（PC で作る自分専用のもの） ─────────────
// 鍵は P-256 で一度だけ作って保存し（PC の住所が変わっても作り直さない）、証明書は起動のときと住所が変わったときに作り直す。
// KeyPort は組み合わせのときに、この公開鍵の SHA-256 を覚えて、以後はそれだけを信じる。
// 証明書の形（DER）はここで組むが、署名は Node の標準（crypto.sign）で行う。

const der = {
  len(n) {
    if (n < 0x80) return Buffer.from([n])
    const b = []
    while (n > 0) { b.unshift(n & 0xff); n >>= 8 }
    return Buffer.from([0x80 | b.length, ...b])
  },
  tlv(tag, body) { return Buffer.concat([Buffer.from([tag]), der.len(body.length), body]) },
  seq(...xs) { return der.tlv(0x30, Buffer.concat(xs)) },
  set(...xs) { return der.tlv(0x31, Buffer.concat(xs)) },
  int(buf) { return der.tlv(0x02, buf[0] & 0x80 ? Buffer.concat([Buffer.from([0]), buf]) : buf) },
  oid(s) {
    const p = s.split('.').map(Number)
    const out = [40 * p[0] + p[1]]
    for (const v of p.slice(2)) {
      const b = [v & 0x7f]
      for (let x = v >> 7; x > 0; x >>= 7) b.unshift(0x80 | (x & 0x7f))
      out.push(...b)
    }
    return der.tlv(0x06, Buffer.from(out))
  },
  utf8(s) { return der.tlv(0x0c, Buffer.from(s, 'utf8')) },
  time(d) { return der.tlv(0x17, Buffer.from(d.toISOString().replace(/[-:T]/g, '').slice(2, 14) + 'Z')) },
  ctx(n, body, constructed = true) { return der.tlv((constructed ? 0xa0 : 0x80) | n, body) },
}

function lanAddresses() {
  return Object.values(os.networkInterfaces()).flat()
    .filter((i) => i && i.family === 'IPv4' && !i.internal).map((i) => i.address).sort()
}

function makeCert(keyPem, ips) {
  const priv = crypto.createPrivateKey(keyPem)
  const spki = crypto.createPublicKey(priv).export({ format: 'der', type: 'spki' })
  const alg = der.seq(der.oid('1.2.840.10045.4.3.2')) // ecdsa-with-SHA256
  const name = der.seq(der.set(der.seq(der.oid('2.5.4.3'), der.utf8('GlassPort PC Bridge'))))
  const now = Date.now()
  const san = der.seq(...ips.map((ip) => der.ctx(7, Buffer.from(ip.split('.').map(Number)), false)), der.ctx(2, Buffer.from('localhost'), false))
  const ext = der.ctx(3, der.seq(der.seq(der.oid('2.5.29.17'), der.tlv(0x04, san))))
  const tbs = der.seq(
    der.ctx(0, der.int(Buffer.from([2]))),
    der.int(crypto.randomBytes(12)),
    alg, name,
    der.seq(der.time(new Date(now - 86400e3)), der.time(new Date(now + 3650 * 86400e3))),
    name, spki, ext,
  )
  const sig = crypto.sign('sha256', tbs, { key: priv, dsaEncoding: 'der' })
  const cert = der.seq(tbs, alg, der.tlv(0x03, Buffer.concat([Buffer.from([0]), sig])))
  return `-----BEGIN CERTIFICATE-----\n${cert.toString('base64').match(/.{1,64}/g).join('\n')}\n-----END CERTIFICATE-----\n`
}

/** 証明書の公開鍵の SHA-256（KeyPort が覚える値。画面には 4 文字ずつ区切って出す） */
function pinOf(keyPem) {
  const spki = crypto.createPublicKey(crypto.createPrivateKey(keyPem)).export({ format: 'der', type: 'spki' })
  return crypto.createHash('sha256').update(spki).digest('hex').toUpperCase()
}

function seal(keyB64, aad, obj) {
  const iv = crypto.randomBytes(12)
  const c = crypto.createCipheriv('aes-256-gcm', Buffer.from(keyB64, 'base64'), iv)
  c.setAAD(Buffer.from(aad))
  const data = Buffer.concat([c.update(JSON.stringify(obj), 'utf8'), c.final(), c.getAuthTag()])
  return { iv: b64u(iv), data: b64u(data) }
}

// ── 登録 API ─────────────────────────────────────────

/** 画面に返す形（トークンは返さない） */
/**
 * REST API と画面に返す形。値（トークン・パスワード・API キーの値）は返さず、保存しているかだけを返す。
 *   { id, label, description, baseUrl, methods, auth, user?, keys?: [{in, name, hasValue}], hasSecret }
 */
function publicApi(a) {
  const out = { id: a.id, label: a.label, description: a.description, baseUrl: a.baseUrl, methods: a.methods, auth: a.auth, created: a.created || 0 }
  if (a.auth === 'basic') out.user = a.authName
  if (a.auth === 'apikey') out.keys = a.keys.map((k) => ({ in: k.in, name: k.name, hasValue: !!k.value }))
  out.headers = a.headers || []
  out.passHeaders = a.passHeaders || []
  out.returnHeaders = a.returnHeaders || []
  for (const k of Object.keys(LIMITS)) out[k] = a[k] ?? LIMITS[k][0]
  // 証明書は名前だけを返す（中身とパスワードは返さない）
  out.cert = a.certP12 ? { label: a.certLabel || 'client.p12' } : null
  out.ca = a.caPem ? { label: a.caLabel || 'ca.pem' } : null
  out.hasSecret = a.auth === 'apikey' ? a.keys.length > 0 && a.keys.every((k) => !!k.value) : a.auth === 'none' ? false : !!a.secret
  return out
}

function checkApi(body, oldId) {
  const id = String(body.id || '').trim()
  if (!ID_RULE.test(id)) return 'id'
  if (id !== oldId && state.apis.some((a) => a.id === id)) return 'dupId'
  let u
  try { u = new URL(String(body.baseUrl || '').trim()) } catch { return 'url' }
  // 試験だけ：エミュレーターから見た PC（http://10.0.2.2）を許す（KeyPort の debug 版と同じ決まり）
  const testHost = TEST && u.protocol === 'http:' && u.hostname === '10.0.2.2'
  if (u.protocol !== 'https:' && !testHost) return 'url'
  const methods = METHODS.filter((m) => (body.methods || []).includes(m))
  if (!methods.length) return 'methods'
  const auth = body.auth ?? 'none'
  if (!AUTHS.includes(auth)) return 'auth'
  const before = state.apis.find((a) => a.id === oldId)
  const same = before?.auth === auth // 値の欄が空なら、同じ種類で保存している値を使う
  let authName = '', secret = '', keys = []
  if (auth === 'bearer') {
    secret = String(body.token || '') || (same ? before.secret : '')
    if (!secret) return 'token'
  }
  if (auth === 'basic') {
    authName = String(body.user ?? (same ? before.authName : '')).trim()
    secret = String(body.password || '') || (same ? before.secret : '')
    if (!authName) return 'user'
    if (!secret) return 'password'
  }
  if (auth === 'apikey') {
    const given = Array.isArray(body.keys) ? body.keys : same ? before.keys.map(({ value, ...k }) => k) : []
    if (!given.length || given.length > MAX_KEYS) return 'keys'
    for (const [i, k] of given.entries()) {
      const name = String(k?.name || '').trim()
      if (!KEY_NAME.test(name)) return 'keyName'
      const old = same ? before.keys[i] : null
      const value = String(k.value || '') || (old && old.name === name ? old.value : '')
      if (!value) return 'keyValue'
      keys.push({ in: k.in === 'query' ? 'query' : 'header', name, value })
    }
  }
  // 付けるヘッダー（決まった値。秘密ではない）と、アプリから渡すヘッダーの名前
  const keyHeaders = keys.filter((k) => k.in === 'header').map((k) => k.name.toLowerCase())
  const headers = []
  const givenHeaders = body.headers ?? before?.headers ?? []
  if (!Array.isArray(givenHeaders) || givenHeaders.length > MAX_HEADERS) return 'headers'
  for (const h of givenHeaders) {
    const name = String(h?.name || '').trim()
    const value = String(h?.value ?? '')
    if (!KEY_NAME.test(name)) return 'headerName'
    if (value.length > 512 || /[\u0000-\u001f\u007f]/.test(value)) return 'headerValue'
    if (RESERVED_HEADERS.includes(name.toLowerCase()) || keyHeaders.includes(name.toLowerCase())) return 'headerReserved'
    headers.push({ name, value })
  }
  const pass = body.passHeaders ?? before?.passHeaders ?? []
  if (!Array.isArray(pass) || pass.length > MAX_PASS) return 'passHeaders'
  const passHeaders = []
  for (const raw of pass) {
    const p = String(raw || '').trim()
    const base = p.endsWith('*') ? p.slice(0, -1) : p
    if (!base || !KEY_NAME.test(base)) return 'passName'
    const hit = (n) => (p.endsWith('*') ? n.startsWith(base.toLowerCase()) : n === base.toLowerCase())
    if (RESERVED_PASS.some(hit) || keyHeaders.some(hit)) return 'passReserved'
    if (!passHeaders.includes(p)) passHeaders.push(p)
  }
  // アプリに返すヘッダー
  const back = body.returnHeaders ?? before?.returnHeaders ?? []
  if (!Array.isArray(back) || back.length > MAX_RETURN) return 'returnHeaders'
  const returnHeaders = []
  for (const raw of back) {
    const p = String(raw || '').trim()
    const base = p.endsWith('*') ? p.slice(0, -1) : p
    if (!base || !KEY_NAME.test(base)) return 'returnName'
    const hit = (n) => (p.endsWith('*') ? n.startsWith(base.toLowerCase()) : n === base.toLowerCase())
    if (RESERVED_RETURN.some(hit)) return 'returnReserved'
    if (!returnHeaders.includes(p)) returnHeaders.push(p)
  }
  // 応答を待つ時間・大きさの上限・キャッシュの秒数（範囲の外は断る）
  const limits = {}
  for (const [k, [def, min, max]] of Object.entries(LIMITS)) {
    const v = body[k] ?? before?.[k] ?? def
    if (!Number.isInteger(v) || v < min || v > max) return k
    limits[k] = v
  }
  // 証明書：送らなければ今のまま、null で外す
  let { certP12 = '', certPassword = '', certLabel = '', caPem = '', caLabel = '' } = before || {}
  if (body.cert === null) { certP12 = ''; certPassword = ''; certLabel = '' }
  else if (body.cert !== undefined) {
    const p12 = Buffer.from(String(body.cert?.p12 || ''), 'base64')
    const pass = String(body.cert?.password ?? '')
    if (!p12.length || p12.length > MAX_FILE) return 'cert'
    try { tls.createSecureContext({ pfx: p12, passphrase: pass }) } catch { return 'cert' }
    certP12 = p12.toString('base64'); certPassword = pass; certLabel = String(body.cert?.label || 'client.p12').slice(0, 80)
  }
  if (body.ca === null) { caPem = ''; caLabel = '' }
  else if (body.ca !== undefined) {
    const pem = String(body.ca?.pem || '')
    if (!pem || pem.length > MAX_FILE) return 'ca'
    try { new crypto.X509Certificate(pem) } catch { return 'ca' }
    caPem = pem; caLabel = String(body.ca?.label || 'ca.pem').slice(0, 80)
  }
  return {
    id,
    created: before?.created || Date.now(),
    label: String(body.label || '').trim().slice(0, 40),
    description: String(body.description || '').trim().slice(0, 200),
    baseUrl: u.toString().replace(/\/$/, ''),
    methods,
    auth,
    authName,
    secret,
    keys,
    headers,
    passHeaders,
    returnHeaders,
    ...limits,
    certP12, certPassword, certLabel, caPem, caLabel,
  }
}

// ── HTTP の下回り ─────────────────────────────────────

function send(res, status, obj, headers = {}) {
  const body = obj === undefined ? '' : JSON.stringify(obj)
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store', ...headers })
  res.end(body)
}

function readJson(req, limit = 1024 * 1024) {
  return new Promise((resolve, reject) => {
    let n = 0
    const chunks = []
    req.on('data', (c) => {
      n += c.length
      if (n > limit) { reject(new Error('too large')); req.destroy() } else chunks.push(c)
    })
    req.on('end', () => {
      try { resolve(chunks.length ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : {}) } catch (e) { reject(e) }
    })
    req.on('error', reject)
  })
}

// ── PC の画面と REST API（127.0.0.1:8780） ──────────────────
//
//   GET    /api/apis                  登録 API の一覧（トークンは返さない。hasSecret だけ）
//   GET    /api/apis/<呼び出し名>
//   PUT    /api/apis/<呼び出し名>       作る・修正する（本文の id が違えば呼び出し名を変える。secret が空なら今のトークンのまま）
//   DELETE /api/apis/<呼び出し名>
//   GET    /api/phones                ペアリングしたスマホ
//   DELETE /api/phones/<id>           ペアリングを解除
//   POST   /api/pairing               スマホに送る 6 桁の番号を出す（5 分）
//   GET    /api/pc  ・ PUT /api/pc     この PC（名前・証明書の公開鍵の SHA-256・IP アドレス）
//   GET    /api/recordings            受け取った録音（新しい順）
//   GET    /api/settings ・ PUT /api/settings  {"recordingsDir"} 録音の受け取りのフォルダ（絶対パス）
//   GET    /api/state                 画面が使うまとめ
//   POST   /api/stop                  PC ブリッジを止める（画面の［終了］、コマンドの stop）
//
// ほかのページから呼ばれないように：Host は localhost か 127.0.0.1 だけ、Origin があれば同じ口だけ、
// 本文のある要求は Content-Type: application/json だけ（ブラウザの単純な送信を断る）。

const UI_HOSTS = new Set([`localhost:${UI_PORT}`, `127.0.0.1:${UI_PORT}`])
const UI_ORIGINS = new Set([...UI_HOSTS].map((h) => `http://${h}`))

const pcInfo = () => ({ id: state.pcId, name: state.pcName, pin: pinOf(state.tlsKey), addresses: certIps, version: VERSION })
const online = (d) => waiters.has(d.id) || Date.now() - (d.lastSeen || 0) < ONLINE_MS
/** スマホ（1 台 1 行）：名前・最後にやり取りした日時・同じ Wi‑Fi にいるか・アドオンごとの様子 */
const phonesInfo = () => state.devices.map((d) => ({
  id: d.id, name: d.name, created: d.created, lastSeen: d.lastSeen || 0, online: online(d),
  tapeport: { pending: new Set((d.pending || []).filter((p) => isTape(p.addon)).map((p) => recBase(p.name))).size, lastUpload: d.lastUpload || 0 },
  keyport: { receives: keyportsOf(d).length > 0, lastDeliver: d.lastDeliver || 0, upToDate: keyportsOf(d).every((k) => d.revs?.[k + '/apis'] === state.rev) },
}))
/** スマホに未取得の録音（同じ Wi‑Fi にいるスマホの、最後の待ち受けで聞いた分） */
const pendingInfo = () => state.devices.filter(online).flatMap((d) =>
  (d.pending || []).filter((p) => isTape(p.addon)).map((p) => ({ phone: d.name, device: d.id, name: p.name, size: p.size })))
/** 録音の頭（yyyyMMdd-HHmmss…）。音と記録をまとめる */
const recBase = (name) => name.replace(/\.(opus|json)$/, '')
/** 届いた録音（1 つの録音を 1 行。音と記録をまとめる。新しい順） */
function tapeRecordings() {
  const by = new Map()
  for (const r of state.received) {
    if (r.addon && !isTape(r.addon)) continue
    const id = recBase(r.name)
    const g = by.get(id) || { id, phone: r.phone, at: 0, audio: null, meta: null }
    if (r.name.endsWith('.opus')) g.audio = r; else g.meta = r
    g.at = Math.max(g.at, r.at)
    by.set(id, g)
  }
  return [...by.values()].map((g) => {
    let m = {}
    if (g.meta && fs.existsSync(g.meta.path)) { try { m = JSON.parse(fs.readFileSync(g.meta.path, 'utf8')) } catch {} }
    const audioOk = !!g.audio && fs.existsSync(g.audio.path)
    const metaOk = !!g.meta && fs.existsSync(g.meta.path)
    return {
      id: g.id, name: typeof m.name === 'string' ? m.name : '', star: m.star === true,
      seconds: typeof m.seconds === 'number' ? m.seconds : null,
      startedAt: typeof m.startedAtMs === 'number' ? m.startedAtMs : null,
      size: g.audio?.size ?? 0, receivedAt: g.at, phone: g.phone,
      audio: audioOk, meta: metaOk, audioPath: audioOk ? g.audio.path : null, metaPath: metaOk ? g.meta.path : null,
    }
  }).sort((a, b) => b.id.localeCompare(a.id))
}
/** 受け取った録音（新しい順。PC から消したものも、消したことが分かるように残す） */
const recordingsInfo = () => state.received.map((r) => ({ ...r, exists: fs.existsSync(r.path) }))
const settingsInfo = () => ({ recordingsDir: recordingsDir(), autoFetch: state.autoFetch !== false })

function newPairingCode() {
  code = { code: String(crypto.randomInt(0, 1_000_000)).padStart(6, '0'), expiresAt: Date.now() + CODE_TTL_MS, tries: 0 }
  return { code: code.code, expiresAt: code.expiresAt }
}

async function ui(req, res) {
  if (!UI_HOSTS.has(req.headers.host || '')) return send(res, 403, { error: 'bad host' })
  const origin = req.headers.origin
  if (origin && !UI_ORIGINS.has(origin)) return send(res, 403, { error: 'bad origin' })
  const u = new URL(req.url, 'http://localhost')
  if (u.pathname.startsWith('/api/v1/')) return apiV1(req, res, u)
  if (req.method === 'GET' && (u.pathname === '/' || u.pathname === '/index.html')) {
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' })
    return res.end(fs.readFileSync(path.join(HERE, 'ui.html')))
  }
  if (!u.pathname.startsWith('/api/')) return send(res, 404, { error: 'not found' })
  if ((req.method === 'PUT' || req.method === 'POST') && !/^application\/json\b/i.test(req.headers['content-type'] || '')) {
    return send(res, 415, { error: 'json required' })
  }

  const [kind, rawId, extra] = u.pathname.split('/').filter(Boolean).slice(1) // api の後ろ
  const id = rawId === undefined ? undefined : decodeURIComponent(rawId)
  if (extra !== undefined) return send(res, 404, { error: 'not found' })
  const m = req.method
  try {
    if (kind === 'stop' && id === undefined) {
      if (m !== 'POST') return send(res, 405, { error: 'method not allowed' })
      send(res, 200, { stopping: true })
      return shutdown('requested')
    }
    if (kind === 'state' && m === 'GET' && id === undefined) {
      const c = activeCode()
      return send(res, 200, {
        pc: pcInfo(), rev: state.rev, apis: state.apis.map(publicApi), devices: phonesInfo(),
        code: c ? { code: c.code, expiresAt: c.expiresAt } : null, now: Date.now(),
        recordings: tapeRecordings().map(({ audioPath, metaPath, ...r }) => r), pending: pendingInfo(), fetching: fetching(),
        settings: settingsInfo(),
      })
    }
    if (kind === 'recordings' && id === undefined) {
      return m === 'GET' ? send(res, 200, recordingsInfo()) : send(res, 405, { error: 'method not allowed' })
    }
    if (kind === 'settings' && id === undefined) {
      if (m === 'GET') return send(res, 200, settingsInfo())
      if (m === 'PUT') {
        const body = await readJson(req)
        if (body.recordingsDir !== undefined) {
          const dir = String(body.recordingsDir || '').trim()
          if (!dir || !path.isAbsolute(dir)) return send(res, 400, { error: 'recordingsDir' })
          // 書けるかを確かめてから変える（変えたあとの録音から新しい場所に置く。前の録音は動かさない）
          try {
            makeDirs(dir)
            const probe = path.join(dir, `.glassport-write-test-${process.pid}`)
            fs.writeFileSync(probe, 'ok'); fs.rmSync(probe)
          } catch { return send(res, 400, { error: 'notWritable' }) }
          state.recordingsDir = dir
          save()
        }
        if (body.autoFetch !== undefined) {
          if (typeof body.autoFetch !== 'boolean') return send(res, 400, { error: 'autoFetch' })
          state.autoFetch = body.autoFetch
          save()
          if (body.autoFetch) wakeAll()
        }
        return send(res, 200, settingsInfo())
      }
      return send(res, 405, { error: 'method not allowed' })
    }
    if (kind === 'apis') {
      if (id === undefined) return m === 'GET' ? send(res, 200, state.apis.map(publicApi)) : send(res, 405, { error: 'method not allowed' })
      const before = state.apis.find((a) => a.id === id)
      if (m === 'GET') return before ? send(res, 200, publicApi(before)) : send(res, 404, { error: 'unknown api' })
      if (m === 'PUT') {
        const body = await readJson(req)
        const r = checkApi({ ...body, id: body.id ?? id }, before ? id : null)
        if (typeof r === 'string') return send(res, 400, { error: r })
        state.apis = state.apis.filter((a) => a.id !== id && a.id !== r.id).concat(r).sort((a, b) => a.id.localeCompare(b.id))
        bump()
        return send(res, before ? 200 : 201, publicApi(r))
      }
      if (m === 'DELETE') {
        if (!before) return send(res, 404, { error: 'unknown api' })
        state.apis = state.apis.filter((a) => a.id !== id)
        bump()
        return send(res, 200, { removed: id })
      }
      return send(res, 405, { error: 'method not allowed' })
    }
    if (kind === 'phones') {
      if (id === undefined) return m === 'GET' ? send(res, 200, phonesInfo()) : send(res, 405, { error: 'method not allowed' })
      if (m !== 'DELETE') return send(res, 405, { error: 'method not allowed' })
      if (!state.devices.some((d) => d.id === id)) return send(res, 404, { error: 'unknown phone' })
      state.devices = state.devices.filter((d) => d.id !== id)
      save()
      // 待ち受けている接続には「知らないスマホ」と返す（スマホは鍵を捨てて止まる）
      const w = waiters.get(id)
      if (w) { waiters.delete(id); clearTimeout(w.timer); send(w.res, 404, { error: 'unknown device' }) }
      return send(res, 200, { unpaired: id })
    }
    if (kind === 'pairing' && id === undefined) {
      if (m === 'POST') return send(res, 200, newPairingCode())
      if (m === 'GET') { const c = activeCode(); return send(res, 200, c ? { code: c.code, expiresAt: c.expiresAt } : null) }
      if (m === 'DELETE') { code = null; return send(res, 200, {}) }
      return send(res, 405, { error: 'method not allowed' })
    }
    if (kind === 'pc' && id === undefined) {
      if (m === 'GET') return send(res, 200, pcInfo())
      if (m === 'PUT') {
        const name = String((await readJson(req)).name || '').trim().slice(0, 40)
        if (!name) return send(res, 400, { error: 'name' })
        state.pcName = name
        save()
        return send(res, 200, pcInfo())
      }
      return send(res, 405, { error: 'method not allowed' })
    }
  } catch (e) {
    return send(res, 400, { error: 'bad request' })
  }
  return send(res, 404, { error: 'not found' })
}

// ── スマホの口（LAN:8781） ────────────────────────────

async function phone(req, res) {
  const u = new URL(req.url, 'http://x')
  if (req.method === 'GET' && u.pathname === '/_hello') {
    return send(res, 200, { app: 'keyport-setup', bridge: 'glassport-pc-bridge', version: VERSION, id: state.pcId, name: state.pcName })
  }
  if (u.pathname.startsWith('/_rec/')) return rec(req, res, u)
  if (req.method === 'POST' && u.pathname === '/_pair') {
    let body
    try { body = await readJson(req, 4096) } catch { return send(res, 400, { error: 'bad request' }) }
    const c = activeCode()
    if (!c) return send(res, 403, { error: 'no code' })
    if (String(body.code || '') !== c.code) {
      c.tries += 1
      return send(res, 403, { error: 'wrong code', left: Math.max(0, CODE_TRIES - c.tries) })
    }
    const addon = String(body.addon ?? '')
    // 前のアドオンごとの連携（KeyPort・TapePort が自分で組む形）は受けない。GlassPort 本体の「PC 連携」でつなぐ
    if (!ADDONS.includes(addon)) return send(res, 400, { error: 'update glassport' })
    const curve = body.curve === 'p256' ? 'p256' : 'x25519'
    const phoneKey = Buffer.from(String(body.phoneKey || ''), 'base64url')
    const pc = keyPair(curve)
    let key
    try { key = sharedKey(pc.privateKey, phoneKey, c.code) } catch { return send(res, 400, { error: 'bad key' }) }
    code = null // 1 回だけ
    const device = {
      id: crypto.randomBytes(12).toString('base64url'),
      name: String(body.phoneName || 'Android').trim().slice(0, 40) || 'Android',
      addon,
      key: key.toString('base64'),
      created: Date.now(),
      lastSeen: Date.now(),
    }
    state.devices.push(device)
    save()
    log('paired a phone:', device.id)
    return send(res, 200, { pcKey: b64u(pc.spki), curve, deviceId: device.id, pcId: state.pcId, pcName: state.pcName })
  }
  if (req.method === 'POST' && u.pathname === '/_link/poll') return poll(req, res, u)
  if (req.method === 'POST' && u.pathname === '/_link/unpair') {
    const d = state.devices.find((x) => x.id === u.searchParams.get('device'))
    if (!d) return send(res, 404, { error: 'unknown device' })
    const e = recCheck(req, d, 'unpair', '', '', '', '')
    if (e) return send(res, 401, { error: e })
    state.devices = state.devices.filter((x) => x.id !== d.id)
    save()
    log('the phone unpaired:', d.id)
    return send(res, 200, { unpaired: true })
  }
  return send(res, 404, { error: 'not found' })
}

// ── 待ち受け（スマホの GlassPort が張る） ─────────────────────

/** 待ち受けている接続：スマホの id → { res, timer } */
const waiters = new Map()
/** ［取得］・API の取得を頼まれている間（この時刻まで。スマホの未取得が無くなったら 0。送れないまま 10 分たったらやめる） */
let fetchUntil = 0
const fetching = () => Date.now() < fetchUntil
/** 取得が終わるのを待っている API の呼び出し */
const fetchDone = []

/** 待ち受けているスマホに、すぐ返事を出す（指示があるか見直す） */
function wakeAll() {
  for (const [id, w] of waiters) {
    const d = state.devices.find((x) => x.id === id)
    const r = d && answerFor(d)
    if (r) { waiters.delete(id); clearTimeout(w.timer); send(w.res, 200, r) }
  }
}

/** このスマホへの指示。無ければ null（待たせる） */
function answerFor(d) {
  const out = { pcName: state.pcName, upload: [], deliver: [] }
  // 登録 API：KeyPort が受け取れて、版が違うとき（KeyPort の id ごとに。前の id と並べて入れているときは両方へ）
  const stale = keyportsOf(d).filter((k) => d.revs?.[k + '/apis'] !== state.rev)
  if (stale.length) {
    const apis = state.apis.map((a) => ({
      id: a.id, label: a.label, description: a.description, baseUrl: a.baseUrl, methods: a.methods,
      auth: a.auth, authName: a.authName, secret: a.secret, keys: a.keys,
      headers: a.headers || [], passHeaders: a.passHeaders || [], returnHeaders: a.returnHeaders || [],
      connectSec: a.connectSec ?? LIMITS.connectSec[0], readSec: a.readSec ?? LIMITS.readSec[0],
      maxMb: a.maxMb ?? LIMITS.maxMb[0], cacheSec: a.cacheSec ?? LIMITS.cacheSec[0],
      certP12: a.certP12 || '', certPassword: a.certPassword || '', certLabel: a.certLabel || '',
      caPem: a.caPem || '', caLabel: a.caLabel || '',
    }))
    for (const addon of stale) {
      out.deliver.push({ addon, kind: 'apis', rev: state.rev, ...seal(d.key, d.id, { rev: state.rev, pcName: state.pcName, apis }) })
    }
  }
  // 録音：自動の取得がオンか、［取得］を頼まれているとき、未取得を全部
  if (state.autoFetch !== false || fetching()) {
    for (const p of d.pending || []) if (isTape(p.addon)) out.upload.push({ addon: p.addon, name: p.name })
  }
  return out.upload.length || out.deliver.length ? out : null
}

/** 取得の頼みが済んだか（同じ Wi‑Fi のスマホに未取得が無い）を見て、待っている API に返す */
function settleFetch() {
  if (pendingInfo().length > 0) return
  fetchUntil = 0
  while (fetchDone.length) fetchDone.shift()()
}

async function poll(req, res, u) {
  const d = state.devices.find((x) => x.id === u.searchParams.get('device'))
  if (!d) return send(res, 404, { error: 'unknown device' })
  let raw
  try { raw = await readBody(req, 256 * 1024) } catch { return send(res, 413, { error: 'too large' }) }
  const e = recCheck(req, d, 'poll', '', crypto.createHash('sha256').update(raw).digest('hex'), '', '')
  if (e) return send(res, 401, { error: e })
  let body
  try { body = JSON.parse(raw.toString('utf8') || '{}') } catch { return send(res, 400, { error: 'bad request' }) }
  d.pending = Array.isArray(body.pending) ? body.pending.filter((p) => p && typeof p.addon === 'string' && REC_NAME.test(String(p.name)))
    .map((p) => ({ addon: p.addon, name: String(p.name), size: Number(p.size) || 0 })).slice(0, 2000) : []
  d.receivers = body.receivers && typeof body.receivers === 'object' ? body.receivers : {}
  const revs = body.revs && typeof body.revs === 'object' ? body.revs : {}
  // 届けた登録 API の版が上がったら、届けた日時を残す
  if (KEYPORTS.some((k) => revs[k + '/apis'] !== undefined && revs[k + '/apis'] !== d.revs?.[k + '/apis'])) d.lastDeliver = Date.now()
  d.revs = revs
  d.lastSeen = Date.now()
  save()
  // 前の待ち受けが残っていれば、空で返す（1 台に 1 本だけ）
  const prev = waiters.get(d.id)
  if (prev) { waiters.delete(d.id); clearTimeout(prev.timer); send(prev.res, 200, { pcName: state.pcName, upload: [], deliver: [] }) }
  settleFetch()
  const now = answerFor(d)
  if (now) return send(res, 200, now)
  const timer = setTimeout(() => {
    if (waiters.get(d.id)?.res !== res) return
    waiters.delete(d.id)
    d.lastSeen = Date.now()
    send(res, 200, { pcName: state.pcName, upload: [], deliver: [] })
  }, POLL_HOLD_MS)
  waiters.set(d.id, { res, timer })
  res.on('close', () => { if (waiters.get(d.id)?.res === res) { waiters.delete(d.id); clearTimeout(timer) } })
}

/** ［取得］：同じ Wi‑Fi のスマホから未取得の録音を取得する。[wait] なら取り終えるまで待つ（10 分まで） */
function requestFetch(wait) {
  const on = state.devices.filter(online)
  if (!on.length) return Promise.resolve({ status: 409, body: { error: 'phone not on wifi' } })
  const n = pendingInfo().length
  if (n === 0) return Promise.resolve({ status: 200, body: { fetched: 0, pending: 0 } })
  fetchUntil = Date.now() + 10 * 60 * 1000
  wakeAll()
  if (!wait) return Promise.resolve({ status: 202, body: { pending: n } })
  return new Promise((resolve) => {
    const done = () => { clearTimeout(t); resolve({ status: 200, body: { fetched: n, pending: 0 } }) }
    const t = setTimeout(() => {
      const i = fetchDone.indexOf(done)
      if (i >= 0) fetchDone.splice(i, 1)
      resolve({ status: 504, body: { error: 'timeout', pending: pendingInfo().length } })
    }, 10 * 60 * 1000)
    fetchDone.push(done)
  })
}

// ── PC の中から使う API（http://127.0.0.1:8780/api/v1/…） ───────────────
//   GET  /api/v1/tapeport/recordings              届いた録音の一覧（1 つの録音を 1 行）
//   GET  /api/v1/tapeport/recordings/<id>/audio   音（audio/ogg。Range の 1 つの範囲に答える）
//   GET  /api/v1/tapeport/recordings/<id>/meta    記録（.json）
//   GET  /api/v1/tapeport/pending                 スマホに未取得の一覧
//   POST /api/v1/tapeport/fetch[?wait=1]          ［取得］と同じ。wait=1 なら取り終えるまで待つ

async function apiV1(req, res, u) {
  const parts = u.pathname.split('/').filter(Boolean).slice(2) // api v1 の後ろ
  const m = req.method
  if (parts[0] !== 'tapeport') return send(res, 404, { error: 'not found' })
  if (parts[1] === 'recordings' && parts.length === 2 && m === 'GET') {
    return send(res, 200, tapeRecordings().map(({ audioPath, metaPath, phone, ...r }) => ({ ...r, phone, files: { audio: audioPath, meta: metaPath } })))
  }
  if (parts[1] === 'recordings' && parts.length === 4 && m === 'GET') {
    const id = decodeURIComponent(parts[2])
    const r = tapeRecordings().find((x) => x.id === id)
    if (!r) return send(res, 404, { error: 'unknown recording' })
    const f = parts[3] === 'audio' ? r.audioPath : parts[3] === 'meta' ? r.metaPath : undefined
    if (f === undefined) return send(res, 404, { error: 'not found' })
    if (!f) return send(res, 404, { error: 'missing file' })
    const size = fs.statSync(f).size
    const type = parts[3] === 'audio' ? 'audio/ogg' : 'application/json; charset=utf-8'
    const range = /^bytes=(\d*)-(\d*)$/.exec(String(req.headers.range || ''))
    if (range && size > 0 && (range[1] || range[2])) {
      let a = range[1] ? Number(range[1]) : Math.max(0, size - Number(range[2]))
      let b = range[1] && range[2] ? Math.min(Number(range[2]), size - 1) : size - 1
      if (a >= size || a > b) { res.writeHead(416, { 'Content-Range': `bytes */${size}` }); return res.end() }
      res.writeHead(206, { 'Content-Type': type, 'Content-Range': `bytes ${a}-${b}/${size}`, 'Content-Length': b - a + 1, 'Accept-Ranges': 'bytes', 'Cache-Control': 'no-store' })
      return fs.createReadStream(f, { start: a, end: b }).pipe(res)
    }
    res.writeHead(200, { 'Content-Type': type, 'Content-Length': size, 'Accept-Ranges': 'bytes', 'Cache-Control': 'no-store' })
    return fs.createReadStream(f).pipe(res)
  }
  if (parts[1] === 'pending' && parts.length === 2 && m === 'GET') {
    return send(res, 200, { online: state.devices.some(online), items: pendingInfo() })
  }
  if (parts[1] === 'fetch' && parts.length === 2 && m === 'POST') {
    const r = await requestFetch(u.searchParams.get('wait') === '1')
    return send(res, r.status, r.body)
  }
  return send(res, 404, { error: 'not found' })
}

// ── 録音の受け取り（TapePort） ───────────────────────────

const recKeyOf = (d) => crypto.createHmac('sha256', Buffer.from(d.key, 'base64')).update(REC_INFO).digest()

/** 署名を確かめる。合わなければ断りの理由を返す */
function recCheck(req, d, kind, name, a, b, c) {
  const time = String(req.headers['x-rec-time'] || '')
  const sig = String(req.headers['x-rec-sig'] || '')
  if (!/^[0-9]{10,16}$/.test(time) || !/^[0-9a-f]{64}$/.test(sig)) return 'signature required'
  if (Math.abs(Date.now() - Number(time)) > REC_CLOCK_MS) return 'clock'
  const want = crypto.createHmac('sha256', recKeyOf(d)).update([kind, d.id, name, a, b, c, time].join('\n')).digest()
  return crypto.timingSafeEqual(want, Buffer.from(sig, 'hex')) ? null : 'bad signature'
}

/** 受け取りのフォルダ（画面で変えられる） */
const recordingsDir = () => state.recordingsDir || DEFAULT_RECORDINGS

/** 名前の頭の日付（yyyyMMdd-…）のフォルダ。無ければ今日 */
function dateDir(name) {
  const m = /^(\d{4})(\d{2})(\d{2})-/.exec(name)
  const d = new Date()
  const day = m ? `${m[1]}-${m[2]}-${m[3]}` : `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  return path.join(recordingsDir(), day)
}

const partOf = (d, name) => path.join(INCOMING_DIR, d.id, name + '.part')
const sizeOf = (f) => { try { return fs.statSync(f).size } catch { return 0 } }
const receivedOf = (d, name) => state.received.find((r) => r.device === d.id && r.name === name && fs.existsSync(r.path))

function readBody(req, limit) {
  return new Promise((resolve, reject) => {
    let n = 0
    const chunks = []
    req.on('data', (c) => {
      n += c.length
      if (n > limit) { reject(new Error('too large')); req.destroy() } else chunks.push(c)
    })
    req.on('end', () => resolve(Buffer.concat(chunks)))
    req.on('error', reject)
  })
}

function sha256File(f) {
  return new Promise((resolve, reject) => {
    const h = crypto.createHash('sha256')
    fs.createReadStream(f).on('data', (c) => h.update(c)).on('end', () => resolve(h.digest('hex'))).on('error', reject)
  })
}

/** 同じ名前が別の中身であるときは、名前に -2・-3… を付ける */
function freeName(dir, name) {
  const ext = path.extname(name)
  const base = name.slice(0, -ext.length)
  for (let i = 1; ; i++) {
    const n = i === 1 ? name : `${base}-${i}${ext}`
    if (!fs.existsSync(path.join(dir, n))) return n
  }
}

async function rec(req, res, u) {
  const d = state.devices.find((x) => x.id === u.searchParams.get('device'))
  if (!d) return send(res, 404, { error: 'unknown device' })
  const name = u.searchParams.get('name') || ''
  if (!REC_NAME.test(name)) return send(res, 400, { error: 'bad name' })
  // 受け取るのは TapePort の録音だけ（署名の名前は「<アドオン>/<名前>」）
  const addon = u.searchParams.get('addon') || ''
  if (!isTape(addon)) return send(res, 400, { error: 'unknown addon' })
  const signed = `${addon}/${name}`
  const part = partOf(d, name)

  if (req.method === 'GET' && u.pathname === '/_rec/status') {
    const want = (u.searchParams.get('sha256') || '').toLowerCase()
    const e = recCheck(req, d, 'status', signed, want, '', '')
    if (e) return send(res, 401, { error: e })
    const r = receivedOf(d, name)
    if (r && (!want || r.sha256 === want)) return send(res, 200, { offset: 0, received: true })
    return send(res, 200, { offset: sizeOf(part), received: false })
  }

  if (req.method === 'POST' && u.pathname === '/_rec/upload') {
    const offset = Number(u.searchParams.get('offset'))
    if (!Number.isSafeInteger(offset) || offset < 0) return send(res, 400, { error: 'bad offset' })
    let body
    try { body = await readBody(req, REC_CHUNK_MAX) } catch { return send(res, 413, { error: 'too large' }) }
    const e = recCheck(req, d, 'upload', signed, String(offset), String(body.length), crypto.createHash('sha256').update(body).digest('hex'))
    if (e) return send(res, 401, { error: e })
    if (offset + body.length > REC_FILE_MAX) return send(res, 413, { error: 'too large' })
    const have = sizeOf(part)
    if (offset > have) return send(res, 409, { error: 'gap', offset: have })
    fs.mkdirSync(path.dirname(part), { recursive: true })
    // 続きから：届いている位置より前から送り直されたら、そこまで切ってから書く
    const fd = fs.openSync(part, fs.existsSync(part) ? 'r+' : 'w')
    try {
      fs.ftruncateSync(fd, offset)
      fs.writeSync(fd, body, 0, body.length, offset)
    } finally {
      fs.closeSync(fd)
    }
    d.lastUpload = Date.now()
    return send(res, 200, { offset: offset + body.length })
  }

  if (req.method === 'POST' && u.pathname === '/_rec/done') {
    const size = u.searchParams.get('size') || ''
    const sha = (u.searchParams.get('sha256') || '').toLowerCase()
    const e = recCheck(req, d, 'done', signed, size, sha, '')
    if (e) return send(res, 401, { error: e })
    const already = receivedOf(d, name)
    if (already && already.sha256 === sha) return send(res, 200, { received: true, path: already.path })
    if (!fs.existsSync(part) || String(sizeOf(part)) !== size) return send(res, 409, { error: 'incomplete', offset: sizeOf(part) })
    const got = await sha256File(part)
    if (got !== sha) {
      fs.rmSync(part, { force: true }) // 中身が違う：はじめから送り直してもらう
      return send(res, 422, { error: 'sha256 mismatch' })
    }
    let target
    if (already && name.endsWith('.json')) {
      target = already.path // .json の送り直し：前の .json を置き換える（名前は下の applyName で付け直す）
    } else {
      const dir = dateDir(name)
      fs.mkdirSync(dir, { recursive: true })
      target = path.join(dir, freeName(dir, name))
    }
    try {
      fs.renameSync(part, target)
    } catch {
      fs.copyFileSync(part, target) // 別のドライブ
      fs.rmSync(part, { force: true })
    }
    const entry = { device: d.id, phone: d.name, addon, name, path: target, size: Number(size), sha256: sha, at: Date.now() }
    state.received = [entry, ...state.received.filter((r) => !(r.device === d.id && r.name === name))].slice(0, REC_KEEP)
    applyName(d, name.replace(/\.(opus|json)$/, ''))
    d.lastUpload = Date.now()
    d.pending = (d.pending || []).filter((p) => !(isTape(p.addon) && p.name === name))
    save()
    log('received a recording file:', name, `${entry.size} bytes`)
    settleFetch()
    return send(res, 200, { received: true, path: entry.path })
  }
  return send(res, 404, { error: 'not found' })
}

/** ファイル名に使えない文字（Windows）を置き換える。空なら null */
function safeName(s) {
  const t = String(s ?? '')
    .replace(/[\u0000-\u001f\u007f<>:"/\\|?*]/g, '_')
    .replace(/\s+/g, ' ')
    .trim()
    .replace(/[. ]+$/, '') // Windows は最後の点と空白を落とす
    .slice(0, 80)
  return t || null
}

/**
 * 録音 [id] の .json の name から、.opus と .json のファイル名を「<id> <name>.<拡張子>」に付け直す（name が無ければ「<id>.<拡張子>」）。
 * .json がまだ届いていなければ何もしない。star などほかの項目は .json に残すだけ。
 */
function applyName(d, id) {
  const of = (ext) => state.received.find((r) => r.device === d.id && r.name === `${id}.${ext}` && fs.existsSync(r.path))
  const json = of('json')
  if (!json) return
  let meta = {}
  try { meta = JSON.parse(fs.readFileSync(json.path, 'utf8')) } catch {}
  const label = safeName(meta.name)
  const base = label ? `${id} ${label}` : id
  for (const r of [of('opus'), json]) {
    if (!r) continue
    const ext = path.extname(r.path)
    const dir = path.dirname(r.path)
    if (path.basename(r.path) === base + ext) continue
    let n = base + ext
    for (let i = 2; fs.existsSync(path.join(dir, n)); i++) n = `${base}-${i}${ext}`
    const to = path.join(dir, n)
    try { fs.renameSync(r.path, to); r.path = to } catch {}
  }
}

const wrap = (handler) => (req, res) => handler(req, res).catch((e) => { log('error:', e?.code || e?.name || 'unknown'); send(res, 500, { error: 'internal' }) })

if (!state.tlsKey) {
  state.tlsKey = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' }).privateKey.export({ format: 'pem', type: 'pkcs8' })
  save()
}
let certIps = lanAddresses()
const phoneServer = https.createServer({ key: state.tlsKey, cert: makeCert(state.tlsKey, certIps) }, wrap(phone))
// PC の住所が変わったら、同じ鍵で証明書を作り直す
setInterval(() => {
  const now = lanAddresses()
  if (now.join(',') === certIps.join(',')) return
  certIps = now
  phoneServer.setSecureContext({ key: state.tlsKey, cert: makeCert(state.tlsKey, certIps) })
}, 60_000).unref()

// ポートが使われている（もう 1 つ動いている、ほかのソフトが使っている）ときは、立ち上げずに終わる（終了コード 3）
const uiServer = http.createServer(wrap(ui))
for (const [srv, port] of [[uiServer, UI_PORT], [phoneServer, PHONE_PORT]]) {
  srv.on('error', (e) => {
    log('cannot listen on port', port + ':', e.code || e.message)
    process.exit(e.code === 'EADDRINUSE' ? 3 : 1)
  })
}
uiServer.listen(UI_PORT, '127.0.0.1', () => phoneServer.listen(PHONE_PORT, '0.0.0.0', () => {
  log(`GlassPort PC ブリッジ ${VERSION} started: http://127.0.0.1:${UI_PORT}/ (phones: ${PHONE_PORT})`)
}))

/** 止める（画面の［終了］・REST の POST /api/stop・コマンドの stop）。返事を返してから終わる */
function shutdown(why) {
  log('stopping:', why)
  for (const [, w] of waiters) { clearTimeout(w.timer); try { send(w.res, 200, { pcName: state.pcName, upload: [], deliver: [] }) } catch {} }
  waiters.clear()
  uiServer.close(); phoneServer.close()
  setTimeout(() => process.exit(0), 300).unref()
}
process.on('SIGINT', () => shutdown('SIGINT'))
process.on('SIGTERM', () => shutdown('SIGTERM'))
