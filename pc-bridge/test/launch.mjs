// 起動と停止の試験：pc-bridge start（裏で起動）・2 つ目の起動・--no-browser・stop・ポートが使われているとき・ログ。
// 使い方：node test/launch.mjs（一時フォルダと 18790・18791 のポートを使う。ブラウザは開かない）
import fs from 'node:fs'
import net from 'node:net'
import os from 'node:os'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const CLI = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'pc-bridge.mjs')
const DATA = fs.mkdtempSync(path.join(os.tmpdir(), 'bridge-launch-'))
const UI_PORT = Number(process.env.LAUNCH_UI_PORT || 18790)
const PHONE_PORT = Number(process.env.LAUNCH_PHONE_PORT || 18791)
const ENV = {
  ...process.env,
  GLASSPORT_BRIDGE_PLAIN: '1', GLASSPORT_BRIDGE_DATA: DATA, GLASSPORT_BRIDGE_RECORDINGS: path.join(DATA, 'rec'),
  GLASSPORT_BRIDGE_UI_PORT: String(UI_PORT), GLASSPORT_BRIDGE_PHONE_PORT: String(PHONE_PORT),
}
let pass = 0, fail = 0
const check = (name, ok, got) => {
  if (ok) { pass++; console.log('PASS ' + name) } else { fail++; console.log('FAIL ' + name + '\n     実際: ' + JSON.stringify(got)?.slice(0, 300)) }
}
const run = (args) => {
  const r = spawnSync(process.execPath, [CLI, ...args], { env: ENV, encoding: 'utf8', timeout: 30_000 })
  let json = null
  try { json = JSON.parse(r.stdout) } catch {}
  return { code: r.status, json, out: r.stdout }
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const up = async () => { try { return (await fetch(`http://127.0.0.1:${UI_PORT}/api/pc`)).ok } catch { return false } }

let c = run(['start', '--no-browser'])
check('start：裏で起動して、すぐ戻る（started）', c.code === 0 && c.json?.started === true && c.json.url === `http://127.0.0.1:${UI_PORT}/`, c)
check('start：起動したあとも動いている', await up())
c = run(['--no-browser'])
check('コマンドなし＝start：動いていれば 2 つ目を立ち上げない', c.code === 0 && c.json?.started === false && c.json.running === true, c)
c = run(['stop'])
check('stop：止める', c.code === 0 && c.json?.stopping === true, c)
await sleep(800)
check('stop：止まった', !(await up()))
check('stop：動いていなければ not running（終了コード 1）', run(['stop']).json?.error === 'not running')

const log = fs.readFileSync(path.join(DATA, 'logs', 'bridge.log'), 'utf8')
check('ログ：起動と停止を書く', /started: http:\/\/127\.0\.0\.1:/.test(log) && /stopping: requested/.test(log), log)

// ポートをほかが使っているときは、起動せずに port in use
const blocker = net.createServer().listen(UI_PORT, '127.0.0.1')
await new Promise((r) => blocker.on('listening', r))
c = run(['start', '--no-browser'])
check('ポートが使われていれば port in use（終了コード 1）', c.code === 1 && c.json?.error === 'port in use', c)
blocker.close()

// ログは 1MB で回し、3 つまで残す
fs.writeFileSync(path.join(DATA, 'logs', 'bridge.log'), 'x'.repeat(1024 * 1024))
fs.writeFileSync(path.join(DATA, 'logs', 'bridge.log.1'), 'old1')
fs.writeFileSync(path.join(DATA, 'logs', 'bridge.log.2'), 'old2')
c = run(['start', '--no-browser'])
run(['stop'])
await sleep(800)
const names = fs.readdirSync(path.join(DATA, 'logs')).sort()
check('ログ：1MB を超えたら回し、3 つまで', names.join() === 'bridge.log,bridge.log.1,bridge.log.2' &&
  fs.statSync(path.join(DATA, 'logs', 'bridge.log.1')).size === 1024 * 1024 && fs.readFileSync(path.join(DATA, 'logs', 'bridge.log.2'), 'utf8') === 'old1', names)

fs.rmSync(DATA, { recursive: true, force: true })
console.log(`== 結果：PASS ${pass} / FAIL ${fail}`)
process.exit(fail ? 1 : 0)
