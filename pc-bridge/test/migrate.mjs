// 前の種類（任意のヘッダー・Cloudflare Access）で保存した登録 API が、起動のときに API キーへ移るか、
// 前の置き場所（KeyPort Setup）の保存を新しい置き場所へ移すかの試験。
// 使い方：node pc-bridge/test/migrate.mjs（自分で PC ブリッジを 8792〜8795 で起動して止める）
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'kps-migrate-'))
const old = {
  pcId: 'p1', pcName: 'PC', rev: 5, devices: [],
  apis: [
    { id: 'hdr', label: '', description: '', baseUrl: 'https://h.example', methods: ['GET'], auth: 'header', authName: 'X-API-Key', secret: 'v-hdr' },
    { id: 'cf', label: '', description: '', baseUrl: 'https://c.example', methods: ['GET'], auth: 'cf-access', authName: 'id.access', secret: 'v-cf' },
    { id: 'tok', label: '', description: '', baseUrl: 'https://t.example', methods: ['GET'], auth: 'bearer', authName: '', secret: 'v-tok' },
  ],
}
fs.writeFileSync(path.join(dir, 'state.json'), JSON.stringify(old))
const server = spawn(process.execPath, [path.join(HERE, '..', 'server.mjs')], {
  env: { ...process.env, KEYPORT_SETUP_PLAIN: '1', KEYPORT_SETUP_DATA: dir, KEYPORT_SETUP_UI_PORT: '8792', KEYPORT_SETUP_PHONE_PORT: '8793' },
  stdio: 'ignore',
})
await new Promise((r) => setTimeout(r, 1500))
let pass = 0, fail = 0
const check = (name, ok, got) => { if (ok) { pass++; console.log('PASS ' + name) } else { fail++; console.log('FAIL ' + name + '\n     実際: ' + JSON.stringify(got)) } }
try {
  const apis = Object.fromEntries((await (await fetch('http://127.0.0.1:8792/api/apis')).json()).map((a) => [a.id, a]))
  check('任意のヘッダー → API キー（ヘッダー 1 つ）', apis.hdr.auth === 'apikey' && JSON.stringify(apis.hdr.keys) === JSON.stringify([{ in: 'header', name: 'X-API-Key', hasValue: true }]), apis.hdr)
  check('Cloudflare Access → API キー（ヘッダー 2 つ）', apis.cf.auth === 'apikey' && apis.cf.keys.map((k) => k.name).join() === 'CF-Access-Client-Id,CF-Access-Client-Secret', apis.cf)
  check('Bearer トークンはそのまま', apis.tok.auth === 'bearer' && apis.tok.hasSecret, apis.tok)
  const saved = JSON.parse(fs.readFileSync(path.join(dir, 'state.json'), 'utf8'))
  check('保存も新しい形に書き直す（値はそのまま、版が上がる）', saved.rev === 6 && !JSON.stringify(saved).includes('cf-access') &&
    saved.apis.find((a) => a.id === 'cf').keys[1].value === 'v-cf' && saved.apis.find((a) => a.id === 'hdr').keys[0].value === 'v-hdr', saved)
} finally {
  server.kill()
  fs.rmSync(dir, { recursive: true, force: true })
}

// 前の置き場所（KeyPort Setup の ~/.keyport-setup）から、新しい置き場所（~/.glassport-bridge）へ移す
const home = fs.mkdtempSync(path.join(os.tmpdir(), 'pcb-home-'))
fs.mkdirSync(path.join(home, '.keyport-setup'))
fs.writeFileSync(path.join(home, '.keyport-setup', 'state.json'), JSON.stringify({ pcId: 'p2', pcName: '前の PC', rev: 3, apis: [],
  devices: [{ id: 'd1', name: 'Pixel', key: Buffer.alloc(32).toString('base64'), created: 1, lastSync: 0 }] }))
const env2 = { ...process.env, HOME: home, GLASSPORT_BRIDGE_PLAIN: '1', GLASSPORT_BRIDGE_UI_PORT: '8794', GLASSPORT_BRIDGE_PHONE_PORT: '8795' }
delete env2.GLASSPORT_BRIDGE_DATA; delete env2.KEYPORT_SETUP_DATA
const server2 = spawn(process.execPath, [path.join(HERE, '..', 'server.mjs')], { env: env2, stdio: 'ignore' })
await new Promise((r) => setTimeout(r, 1500))
try {
  const st = await (await fetch('http://127.0.0.1:8794/api/state')).json()
  check('前の置き場所の保存を読む（PC の id）', st.pc.id === 'p2', st)
  // 前のアドオンごとの連携は使わない（本体の PC 連携でつなぎ直す）。消さずに oldDevices へ移し、スマホの一覧には出さない
  check('前に組んだスマホは一覧に出さない', st.devices.length === 0, st.devices)
  const moved = JSON.parse(fs.readFileSync(path.join(home, '.glassport-bridge', 'state.json'), 'utf8'))
  check('前に組んだスマホは oldDevices に残す（KeyPort）', moved.oldDevices?.length === 1 && moved.oldDevices[0].addon === 'keyport', moved.oldDevices)
  check('新しい置き場所に移し、前のファイルは名前を変える', fs.existsSync(path.join(home, '.glassport-bridge', 'state.json')) &&
    !fs.existsSync(path.join(home, '.keyport-setup', 'state.json')) && fs.existsSync(path.join(home, '.keyport-setup', 'state.json.moved')))
} finally {
  server2.kill()
  fs.rmSync(home, { recursive: true, force: true })
}
console.log(`== 結果：PASS ${pass} / FAIL ${fail}`)
process.exit(fail ? 1 : 0)
