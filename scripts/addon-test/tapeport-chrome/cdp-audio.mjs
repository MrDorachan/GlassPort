// エミュレーターの Chrome で、TapePort の長い録音を <audio>（crossOrigin、WebAudio の小さな声を大きくするのと同じ形）で再生・シークする
// 使い方：node cdp-audio.mjs <録音の id>（adb forward tcp:9222 localabstract:chrome_devtools_remote、adb reverse tcp:8090 済み）
const id = process.argv[2]
const pageUrl = 'http://localhost:8090/audio.html'
const list = await (await fetch('http://127.0.0.1:9222/json')).json()
const page = list.find(p => p.url === pageUrl)
setTimeout(() => { console.log('timeout'); process.exit(2) }, 60000)
const ws = new WebSocket(page.webSocketDebuggerUrl)
await new Promise(r => ws.addEventListener('open', r))
let n = 0
function send(method, params = {}) {
  const mid = ++n
  ws.send(JSON.stringify({ id: mid, method, params }))
  return new Promise(r => ws.addEventListener('message', function h(m) { const d = JSON.parse(m.data); if (d.id === mid) { ws.removeEventListener('message', h); r(d.result) } }))
}
const ev = async expr => (await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true, userGesture: true }))?.result?.value


const out = await ev(`(async () => {
  const a = document.createElement('audio')
  a.crossOrigin = 'anonymous'
  a.muted = true
  a.src = 'http://127.0.0.1:8770/tapeport/file?id=${id}'
  document.body.append(a)
  const ctx = new AudioContext()
  const node = ctx.createMediaElementSource(a)
  const comp = ctx.createDynamicsCompressor()
  node.connect(comp).connect(ctx.destination)
  const wait = ms => new Promise(r => setTimeout(r, ms))
  const log = []
  a.addEventListener('error', () => log.push('error ' + (a.error && a.error.code)))
  try { await a.play() } catch (e) { log.push('play ' + e) }
  await wait(4000)
  const t1 = a.currentTime
  const dur = a.duration
  a.currentTime = Math.max(0, (isFinite(dur) ? dur : 400) - 8)
  await wait(4000)
  const t2 = a.currentTime
  a.currentTime = 200
  await wait(3000)
  const t3 = a.currentTime
  return JSON.stringify({ t1, dur, t2, t3, paused: a.paused, ended: a.ended, readyState: a.readyState, log })
})()`)
console.log(out)
ws.close()
process.exit(0)
