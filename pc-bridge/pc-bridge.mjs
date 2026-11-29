#!/usr/bin/env node
// GlassPort PC ブリッジのコマンド。start（コマンドなしと同じ）で PC ブリッジを裏で起動し、
// ほかのコマンドは動いている PC ブリッジの REST API（http://127.0.0.1:8780/api）を呼ぶ。
// 結果は JSON で標準出力に出す。失敗したら終了コード 1 と {"error": …}。
// 使い方は README.md の「コマンド」。

import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { spawn } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const envOf = (name) => process.env['GLASSPORT_BRIDGE_' + name] ?? process.env['KEYPORT_SETUP_' + name]
const BASE = (envOf('URL') || `http://127.0.0.1:${envOf('UI_PORT') || 8780}`).replace(/\/$/, '')
/** 起動に失敗したときに見るログの場所（server.mjs と同じ決め方） */
const LOG_HINT = path.join(envOf('DATA') || (process.platform === 'win32'
  ? path.join(process.env.LOCALAPPDATA || os.homedir(), 'GlassPortBridge')
  : path.join(os.homedir(), '.glassport-bridge')), 'logs', 'bridge.log')
const argv = process.argv.slice(2)
const flags = new Set(['--secret-stdin', '--token-stdin', '--no-cert', '--no-ca', '--wait', '--no-browser'])
const positional = []
const opts = {}
const keySpecs = [] // --key・--header・--pass-header は何度でも書ける
const headerSpecs = []
const passSpecs = []
const returnSpecs = []
for (let i = 0; i < argv.length; i++) {
  const a = argv[i]
  if (flags.has(a)) opts[a] = true
  else if (a === '--key') keySpecs.push(argv[++i] ?? '')
  else if (a === '--header') headerSpecs.push(argv[++i] ?? '')
  else if (a === '--pass-header') passSpecs.push(argv[++i] ?? '')
  else if (a === '--return-header') returnSpecs.push(argv[++i] ?? '')
  else if (a.startsWith('--')) opts[a] = argv[++i]
  else positional.push(a)
}
const secretStdin = opts['--secret-stdin'] || opts['--token-stdin']
const [cmd, name] = positional

const USAGE_JA = `使い方：pc-bridge [コマンド]
  start [--no-browser]         PC ブリッジを裏で起動し、画面をブラウザで開く（コマンドなしと同じ。動いていれば画面だけ開く）
  stop                         PC ブリッジを止める
  list                         登録 API の一覧
  show <呼び出し名>
  add <呼び出し名> [項目]        登録 API を作る（同じ呼び出し名があれば失敗）
  set <呼び出し名> [項目]        登録 API を修正する（指定しない項目は今の値のまま）
  remove <呼び出し名>
  phones                       連携したスマホ（1 台 1 行）
  unpair <スマホの id>
  pair                         スマホと組む 6 桁の番号を出す
  pc [--name <PC の名前>]       この PC
  recordings                   届いた録音（1 つの録音を 1 行）
  pending                      スマホに未取得の録音
  fetch [--wait]               録音を取得する（--wait で取り終えるまで待つ）
  settings [--recordings <フォルダ>] [--auto on|off]  録音の保存先と、自動で取得するか
項目：--label <表示名> --description <何をするか> --url <URL> --methods GET,PUT --rename <新しい呼び出し名>
認証：--auth none|apikey|bearer|basic
      apikey：--key header:<名前> か --key query:<名前>（何度でも）。値は --secret-stdin で 1 行に 1 つずつ
      bearer：トークンを --secret-stdin で
      basic ：--user <ユーザー名>、パスワードを --secret-stdin で
ヘッダー：--header "<名前>: <値>"（付けるヘッダー。何度でも。--header "" で全部外す）
      --pass-header <名前>（アプリから渡すヘッダー。X-Foo-* で頭が同じもの。何度でも。--pass-header "" で全部外す）
      --return-header <名前>（アプリに返すヘッダー。書き方は --pass-header と同じ）
応答：--connect-timeout <秒 1〜30> --read-timeout <秒 1〜120> --max-mb <1〜20> --cache-sec <0〜86400>
証明書：--cert <.p12 のファイル>（パスワードは --secret-stdin の最後の行）--no-cert
      --ca <.pem のファイル> --no-ca`

const USAGE_EN = `Usage: pc-bridge [command]
  start [--no-browser]         Start PC Bridge in the background and open its page in the browser (same as no command; if it is running, just open the page)
  stop                         Stop PC Bridge
  list                         Registered APIs
  show <name>
  add <name> [fields]          Create a registered API (fails if the name exists)
  set <name> [fields]          Update a registered API (fields you leave out keep their values)
  remove <name>
  phones                       Linked phones (one row per phone)
  unpair <phone id>
  pair                         Issue a 6-digit number for linking a phone
  pc [--name <PC name>]        This PC
  recordings                   Recordings that arrived (one row per recording)
  pending                      Recordings not fetched yet from the phone
  fetch [--wait]               Fetch recordings (--wait waits until done)
  settings [--recordings <folder>] [--auto on|off]  Recordings folder and automatic fetching
Fields: --label <display name> --description <what it does> --url <URL> --methods GET,PUT --rename <new name>
Auth: --auth none|apikey|bearer|basic
      apikey: --key header:<name> or --key query:<name> (repeatable). Values on --secret-stdin, one per line
      bearer: the token on --secret-stdin
      basic : --user <user name>, the password on --secret-stdin
Headers: --header "<name>: <value>" (headers to add; repeatable; --header "" removes all)
      --pass-header <name> (headers passed from apps; X-Foo-* matches a prefix; repeatable; --pass-header "" removes all)
      --return-header <name> (headers returned to apps; same format as --pass-header)
Response: --connect-timeout <sec 1-30> --read-timeout <sec 1-120> --max-mb <1-20> --cache-sec <0-86400>
Certificates: --cert <.p12 file> (its password is the last line of --secret-stdin) --no-cert
      --ca <.pem file> --no-ca`
const USAGE = (Intl.DateTimeFormat().resolvedOptions().locale || '').toLowerCase().startsWith('ja') ? USAGE_JA : USAGE_EN
if (argv.includes('--help')) { console.log(USAGE); process.exit(0) }

function done(obj) {
  console.log(JSON.stringify(obj, null, 2))
  process.exit(0)
}

function fail(error, extra = {}) {
  console.log(JSON.stringify({ error, ...extra }))
  process.exit(1)
}

async function api(method, path, body) {
  let r
  try {
    r = await fetch(`${BASE}/api/${path}`, {
      method,
      headers: body ? { 'Content-Type': 'application/json' } : {},
      body: body && JSON.stringify(body),
    })
  } catch {
    fail('not running', { url: BASE })
  }
  const json = await r.json().catch(() => null)
  if (!r.ok) fail(json?.error || `http ${r.status}`)
  return json
}

async function readStdin() {
  const chunks = []
  for await (const c of process.stdin) chunks.push(c)
  return Buffer.concat(chunks).toString('utf8').trim()
}

/** 項目の指定から、送る本文を作る（指定の無い項目は [before] の値。値を指定しなければ保存している値のまま） */
async function bodyFrom(before) {
  // コマンドの履歴に値を残さない（値は標準入力から）
  for (const f of ['--token', '--password', '--secret', '--value']) if (opts[f] !== undefined) fail('use --secret-stdin')
  const methods = opts['--methods']?.toUpperCase().split(',').map((m) => m.trim()).filter(Boolean)
  const auth = opts['--auth'] ?? before?.auth ?? 'none'
  const lines = secretStdin ? (await readStdin()).split(/\r?\n/) : []
  const body = {
    id: opts['--rename'] ?? name,
    label: opts['--label'] ?? before?.label ?? '',
    description: opts['--description'] ?? before?.description ?? '',
    baseUrl: opts['--url'] ?? before?.baseUrl ?? '',
    methods: methods ?? before?.methods ?? ['GET'],
    auth,
  }
  if (auth === 'bearer') body.token = lines[0] ?? ''
  if (auth === 'basic') { body.user = opts['--user'] ?? before?.user ?? ''; body.password = lines[0] ?? '' }
  if (auth === 'apikey' && keySpecs.length) {
    body.keys = keySpecs.map((spec, i) => {
      const m = /^(header|query):(.+)$/.exec(spec)
      if (!m) fail('bad --key', { key: spec, expected: 'header:<名前> か query:<名前>' })
      return { in: m[1], name: m[2].trim(), value: lines[i] ?? '' }
    })
  }
  if (headerSpecs.length) {
    body.headers = headerSpecs.filter((h) => h !== '').map((spec) => {
      const i = spec.indexOf(':')
      if (i <= 0) fail('bad --header', { header: spec, expected: '<名前>: <値>' })
      return { name: spec.slice(0, i).trim(), value: spec.slice(i + 1).trim() }
    })
  }
  if (passSpecs.length) body.passHeaders = passSpecs.filter((p) => p !== '')
  if (returnSpecs.length) body.returnHeaders = returnSpecs.filter((p) => p !== '')
  for (const [flag, key] of [['--connect-timeout', 'connectSec'], ['--read-timeout', 'readSec'], ['--max-mb', 'maxMb'], ['--cache-sec', 'cacheSec']]) {
    if (opts[flag] === undefined) continue
    const n = Number(opts[flag])
    if (!Number.isInteger(n)) fail('bad ' + flag)
    body[key] = n
  }
  const read = (file) => { try { return fs.readFileSync(file) } catch { fail('cannot read file', { file }) } }
  if (opts['--no-cert']) body.cert = null
  else if (opts['--cert']) {
    // 証明書のパスワードは、標準入力のほかの値（トークンなど）のあとの行
    const used = auth === 'apikey' ? keySpecs.length : auth === 'bearer' || auth === 'basic' ? 1 : 0
    body.cert = { p12: read(opts['--cert']).toString('base64'), label: path.basename(opts['--cert']), password: lines[used] ?? '' }
  }
  if (opts['--no-ca']) body.ca = null
  else if (opts['--ca']) body.ca = { pem: read(opts['--ca']).toString('utf8'), label: path.basename(opts['--ca']) }
  return body
}

const enc = encodeURIComponent

switch (cmd) {
  case 'list':
    done(await api('GET', 'apis'))
    break
  case 'show':
    if (!name) fail('name required')
    done(await api('GET', `apis/${enc(name)}`))
    break
  case 'add': {
    if (!name) fail('name required')
    if ((await api('GET', 'apis')).some((a) => a.id === name)) fail('dupId')
    done(await api('PUT', `apis/${enc(name)}`, await bodyFrom(null)))
    break
  }
  case 'set': {
    if (!name) fail('name required')
    const before = (await api('GET', 'apis')).find((a) => a.id === name)
    if (!before) fail('unknown api')
    done(await api('PUT', `apis/${enc(name)}`, await bodyFrom(before)))
    break
  }
  case 'remove':
    if (!name) fail('name required')
    done(await api('DELETE', `apis/${enc(name)}`))
    break
  case 'phones':
    done(await api('GET', 'phones'))
    break
  case 'unpair':
    if (!name) fail('id required')
    done(await api('DELETE', `phones/${enc(name)}`))
    break
  case 'pair':
    done(await api('POST', 'pairing', {}))
    break
  case 'pc':
    done(opts['--name'] ? await api('PUT', 'pc', { name: opts['--name'] }) : await api('GET', 'pc'))
    break
  case 'recordings':
    done(await api('GET', 'v1/tapeport/recordings'))
    break
  case 'pending':
    done(await api('GET', 'v1/tapeport/pending'))
    break
  case 'fetch':
    done(await api('POST', 'v1/tapeport/fetch' + (opts['--wait'] ? '?wait=1' : ''), {}))
    break
  case 'settings':
    {
      const body = {}
      if (opts['--recordings']) body.recordingsDir = opts['--recordings']
      if (opts['--auto']) body.autoFetch = opts['--auto'] === 'on'
      done(Object.keys(body).length ? await api('PUT', 'settings', body) : await api('GET', 'settings'))
    }
    break
  case undefined:
  case 'start':
    await start()
    break
  case 'stop':
    if (!(await running())) fail('not running', { url: BASE })
    done(await api('POST', 'stop', {}))
    break
  case 'help':
  case '--help':
  case '-h':
    console.log(USAGE)
    process.exit(0)
    break
  default:
    console.error(USAGE)
    process.exit(1)
}

/** 動いている PC ブリッジがあるか（/api/pc が答えるか） */
async function running() {
  try {
    const r = await fetch(`${BASE}/api/pc`, { signal: AbortSignal.timeout(1500) })
    const j = await r.json()
    return r.ok && typeof j?.id === 'string'
  } catch {
    return false
  }
}

/** 既定のブラウザで画面を開く（開けなくても止めない） */
function openBrowser(url) {
  const [command, args] = process.platform === 'win32' ? ['rundll32.exe', ['url.dll,FileProtocolHandler', url]]
    : process.platform === 'darwin' ? ['open', [url]] : ['xdg-open', [url]]
  try {
    const c = spawn(command, args, { detached: true, stdio: 'ignore', windowsHide: true })
    c.on('error', () => {})
    c.unref()
  } catch {}
}

/**
 * 起動：PC ブリッジを裏で動かし、画面をブラウザで開く（--no-browser で開かない）。
 * すでに動いていれば、もう 1 つは立ち上げず、画面だけを開く。
 */
async function start() {
  const url = `${BASE}/`
  const browser = !opts['--no-browser']
  if (await running()) {
    if (browser) openBrowser(url)
    done({ running: true, started: false, url })
  }
  const child = spawn(process.execPath, [path.join(HERE, 'server.mjs')], { detached: true, stdio: 'ignore', windowsHide: true, env: process.env })
  let exited = null
  child.on('exit', (code) => { exited = code ?? 1 })
  child.unref()
  for (let i = 0; i < 60; i++) {
    await new Promise((r) => setTimeout(r, 250))
    if (exited !== null) fail(exited === 3 ? 'port in use' : 'did not start', { code: exited, log: LOG_HINT })
    if (await running()) {
      if (browser) openBrowser(url)
      done({ running: true, started: true, url, pid: child.pid })
    }
  }
  fail('did not start', { log: LOG_HINT })
}
