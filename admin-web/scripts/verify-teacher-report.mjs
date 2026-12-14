// 教师端家长报告页点击级验证：经 Chrome DevTools 协议派发真实鼠标事件。
// 用法：E2E_PHONE=<手机号> E2E_PASSWORD=<密码> npm run verify:report
// 可选环境变量：E2E_BASE_URL E2E_API_BASE E2E_STUDENT_ID E2E_CDP_PORT E2E_CHROME
// 未探测到远程调试端口时会自动拉起 headless Chrome，脚本结束时自动回收进程与临时 profile。
import { spawn } from 'node:child_process'
import { mkdtempSync, rmSync } from 'node:fs'
import { connect } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const APP = (process.env.E2E_BASE_URL || 'http://localhost:5174').replace(/\/+$/, '')
const API = (process.env.E2E_API_BASE || 'http://localhost:8080').replace(/\/+$/, '')
const STUDENT = process.env.E2E_STUDENT_ID || '2067904837332308468'
const PORT = Number(process.env.E2E_CDP_PORT || 9222)
const CHROME = process.env.E2E_CHROME || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
const PHONE = process.env.E2E_PHONE || ''
const PASSWORD = process.env.E2E_PASSWORD || ''
const CDP = `http://127.0.0.1:${PORT}`

if (!PHONE || !PASSWORD) {
  console.log('缺少必填环境变量 E2E_PHONE 或 E2E_PASSWORD')
  console.log('用法: E2E_PHONE=<手机号> E2E_PASSWORD=<密码> npm run verify:report')
  console.log('可选: E2E_BASE_URL E2E_API_BASE E2E_STUDENT_ID E2E_CDP_PORT E2E_CHROME')
  process.exit(2)
}

const sleep = ms => new Promise(r => setTimeout(r, ms))
const results = []
const consoleErrors = []

function record(name, ok, detail) {
  results.push({ name, ok, detail })
  console.log(`${ok ? 'PASS' : 'FAIL'} | ${name} | ${detail}`)
}

// 同步阻塞，仅用于清理阶段等待子进程退出
function blockSleep(ms) {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms)
}

// 后端编译会触发 devtools 热重启，重启窗口内登录必然失败。先探测端口，避免把重启误判成用例失败。
async function waitForBackend(host, port, attempts = 30, interval = 1000) {
  for (let i = 1; i <= attempts; i++) {
    const ready = await new Promise(resolve => {
      const socket = connect({ host, port })
      const finish = value => { socket.removeAllListeners(); socket.destroy(); resolve(value) }
      socket.setTimeout(1000, () => finish(false))
      socket.once('connect', () => finish(true))
      socket.once('error', () => finish(false))
    })
    if (ready) {
      if (i > 1) console.log(`INFO | 后端第 ${i} 次探测就绪 | ${host}:${port}`)
      return true
    }
    if (i === 1) console.log(`INFO | 等待后端就绪 | ${host}:${port}`)
    await sleep(interval)
  }
  return false
}

const apiHost = new URL(API)
if (!await waitForBackend(apiHost.hostname, Number(apiHost.port || (apiHost.protocol === 'https:' ? 443 : 80)))) {
  console.log(`FATAL | 后端 30 秒内未就绪 | ${API}`)
  process.exit(3)
}

let chromeProc = null
let profileDir = ''
let cleaned = false

async function probeCdp() {
  try {
    const res = await fetch(`${CDP}/json/version`)
    return res.ok ? await res.json() : null
  } catch {
    return null
  }
}

// 已有调试端口视为外部 Chrome，只连接不接管；否则自行拉起 headless 实例
async function ensureChrome() {
  if (await probeCdp()) {
    console.log('INFO | 复用已存在调试端口的 Chrome | ' + CDP)
    return
  }
  profileDir = mkdtempSync(join(tmpdir(), 'verify-report-profile-'))
  chromeProc = spawn(CHROME, [
    '--headless=new',
    `--remote-debugging-port=${PORT}`,
    `--user-data-dir=${profileDir}`,
    '--no-first-run',
    '--no-default-browser-check',
    '--disable-gpu',
    'about:blank',
  ], { stdio: 'ignore' })
  chromeProc.on('error', err => console.log('FATAL | Chrome 启动失败 | ' + err.message))
  const deadline = Date.now() + 15000
  while (Date.now() < deadline) {
    if (await probeCdp()) {
      console.log(`INFO | 已自动启动 headless Chrome | port=${PORT} pid=${chromeProc.pid}`)
      return
    }
    await sleep(300)
  }
  throw new Error(`Chrome 调试端口 ${PORT} 在 15 秒内未就绪`)
}

function cleanup() {
  if (cleaned) return
  cleaned = true
  if (chromeProc && chromeProc.exitCode === null) {
    try { chromeProc.kill('SIGTERM') } catch { /* 进程可能已退出 */ }
    blockSleep(400)
    if (chromeProc.exitCode === null) {
      try { chromeProc.kill('SIGKILL') } catch { /* 进程可能已退出 */ }
      blockSleep(200)
    }
  }
  if (profileDir) {
    try { rmSync(profileDir, { recursive: true, force: true }) } catch { /* 目录可能已被清理 */ }
  }
}

process.on('exit', cleanup)
for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP']) {
  process.on(signal, () => {
    cleanup()
    process.exit(signal === 'SIGINT' ? 130 : 143)
  })
}

async function main() {
  await ensureChrome()
  const ver = await probeCdp()
  if (!ver) throw new Error('Chrome 调试端口未就绪')

  const target = await (await fetch(`${CDP}/json/new?` + encodeURIComponent('about:blank'), { method: 'PUT' })).json()
  const ws = new WebSocket(target.webSocketDebuggerUrl)
  const pending = new Map()
  let seq = 0
  ws.addEventListener('message', ev => {
    const msg = JSON.parse(ev.data)
    if (msg.id && pending.has(msg.id)) { pending.get(msg.id)(msg); pending.delete(msg.id); return }
    if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') {
      consoleErrors.push((msg.params.args || []).map(a => a.value ?? a.description ?? '').join(' ').slice(0, 200))
    }
    if (msg.method === 'Runtime.exceptionThrown') {
      consoleErrors.push('exception: ' + (msg.params.exceptionDetails?.exception?.description || '').slice(0, 200))
    }
  })
  await new Promise(r => ws.addEventListener('open', r))

  const send = (method, params = {}) => new Promise((resolve, reject) => {
    const id = ++seq
    pending.set(id, m => m.error ? reject(new Error(method + ' ' + JSON.stringify(m.error))) : resolve(m.result))
    ws.send(JSON.stringify({ id, method, params }))
  })

  await send('Page.enable')
  await send('Runtime.enable')
  await send('Network.enable')
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false })

  async function evaluate(expression, awaitPromise = false) {
    const r = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise, userGesture: true })
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text)
    return r.result.value
  }
  async function waitFor(expression, label, timeout = 25000) {
    const t0 = Date.now()
    while (Date.now() - t0 < timeout) {
      try { if (await evaluate(expression)) return true } catch { /* 导航中上下文可能失效 */ }
      await sleep(200)
    }
    throw new Error('等待超时: ' + label)
  }
  async function goto(url, waitExpr, label) {
    await send('Page.navigate', { url })
    await sleep(500)
    await waitFor(`document.readyState === 'complete'`, '页面加载')
    if (waitExpr) await waitFor(waitExpr, label || waitExpr)
  }
  function setValue(selector, value) {
    return evaluate(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      if (!el) return false;
      const desc = Object.getOwnPropertyDescriptor(el.constructor.prototype, 'value');
      desc.set.call(el, ${JSON.stringify(value)});
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return true;
    })()`)
  }
  async function rectOf(text) {
    return evaluate(`(() => {
      const want = ${JSON.stringify(text)};
      const nodes = [...document.querySelectorAll('button, .el-button, .seg-item, a, .el-message-box__btns button')];
      const el = nodes.find(n => n.innerText.replace(/\\s+/g, ' ').trim() === want)
        || nodes.find(n => n.innerText.replace(/\\s+/g, ' ').includes(want));
      if (!el) return null;
      el.scrollIntoView({ block: 'center' });
      const r = el.getBoundingClientRect();
      if (!r.width && !r.height) return null;
      return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
    })()`)
  }
  async function mouseClick(text) {
    const r = await rectOf(text)
    if (!r) throw new Error('未找到可点击元素: ' + text)
    await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: r.x, y: r.y })
    await send('Input.dispatchMouseEvent', { type: 'mousePressed', x: r.x, y: r.y, button: 'left', clickCount: 1, buttons: 1 })
    await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: r.x, y: r.y, button: 'left', clickCount: 1, buttons: 0 })
    return r
  }
  async function click(text) {
    await mouseClick(text)
    await sleep(200)
  }
  async function publicJson(path) {
    return (await fetch(`${API}${path}`)).json()
  }

  // 1. 登录
  await goto(APP + '/', 'true')
  await evaluate('localStorage.clear()')
  await goto(APP + '/login', `!!document.querySelector('input[aria-label="手机号"]')`, '登录页渲染')
  await setValue('input[aria-label="手机号"]', PHONE)
  await setValue('input[autocomplete="current-password"]', PASSWORD)
  await click('登录')
  await waitFor(`!!localStorage.getItem('token')`, '登录成功', 20000)
  const role = await evaluate(`localStorage.getItem('role')`)
  record('教师登录', true, `role=${role}`)

  // 2. 打开家长报告页
  await goto(`${APP}/report/parent?studentId=${STUDENT}&period=month`, `!!document.querySelector('.report-hero')`, '报告渲染')

  const geo = await evaluate(`(() => {
    const bar = document.querySelector('.report-toolbar');
    const kids = [...bar.children].map(el => ({ top: Math.round(el.getBoundingClientRect().top), h: Math.round(el.getBoundingClientRect().height) }));
    return {
      barHeight: Math.round(bar.getBoundingClientRect().height),
      rowTops: [...new Set(kids.map(k => k.top))],
      segs: [...document.querySelectorAll('.seg-item')].map(el => ({ t: el.innerText.trim(), active: el.classList.contains('active') })),
      actions: [...document.querySelectorAll('.toolbar-actions .el-button')].map(el => el.innerText.trim()),
      hero: document.querySelector('.hero-eyebrow').innerText.trim(),
      sections: [...document.querySelectorAll('.section-head h2')].map(h => h.innerText.trim()),
      mask: {
        hasBody: !!document.querySelector('.report-body'),
        toolbarInsideBody: !!document.querySelector('.report-body .report-toolbar'),
      },
    };
  })()`)
  record('工具栏单行', (Math.max(...geo.rowTops) - Math.min(...geo.rowTops)) <= 8 && geo.barHeight <= 64,
    `高度=${geo.barHeight}px 行基線=${geo.rowTops.join(',')}`)
  record('周期分段控件', geo.segs.length === 3 && geo.segs.find(s => s.t === '月报')?.active === true,
    geo.segs.map(s => `${s.t}${s.active ? '*' : ''}`).join(' '))
  record('右侧动作按钮', geo.actions.join('|') === '家长链接|访问码|保存长图|打印 / PDF', geo.actions.join('|'))
  record('分区结构', geo.sections.length === 5, geo.sections.join(' / '))
  record('加载遮罩范围', geo.mask.hasBody && !geo.mask.toolbarInsideBody,
    `内容区容器存在=${geo.mask.hasBody} 工具栏在内容区外=${!geo.mask.toolbarInsideBody}`)

  // 3. 点击「家长链接」，用返回的 token 调公开接口回验
  await waitFor(`!document.querySelector('.el-loading-mask')`, '加载遮罩消失')
  await click('家长链接')
  let shareMsg = ''
  for (let attempt = 0; attempt < 2 && !shareMsg; attempt++) {
    if (attempt > 0) { await sleep(800); await click('家长链接') }
    for (let i = 0; i < 25; i++) {
      shareMsg = await evaluate(`(() => { const m = [...document.querySelectorAll('.el-message')]; const el = m[m.length - 1]; return el ? el.innerText.replace(/\\s+/g, ' ').trim() : ''; })()`)
      if (shareMsg) break
      await sleep(200)
    }
  }
  const btnState = await evaluate(`(() => { const b = [...document.querySelectorAll('.toolbar-actions .el-button')].find(e => e.innerText.includes('家长链接')); return b ? { loading: b.classList.contains('is-loading'), disabled: b.disabled, cls: b.className } : null; })()`)
  const shareUrl = (shareMsg.match(/http\S+/) || [])[0] || ''
  const shareToken = (shareUrl.match(/[?&]token=([^&\s]+)/) || [])[1] || ''
  let shareOk = false
  let shareDetail = '无 token'
  if (shareToken) {
    try {
      const r = await publicJson(`/api/public/report/${shareToken}`)
      const count = r.data?.report?.subjectResults?.length || 0
      shareOk = r.code === '200' && count > 0
      shareDetail = `code=${r.code} 学科数=${count}`
    } catch (err) {
      shareDetail = '公开接口异常: ' + err.message
    }
  }
  record('点击「家长链接」', /已生成/.test(shareMsg) && shareOk,
    `${shareMsg.slice(0, 80)} | ${shareDetail} | btn=${JSON.stringify(btnState)}`)

  // 4. 点击「访问码」，用返回的码调公开接口回验
  await click('访问码')
  await waitFor(`!!document.querySelector('.el-message-box')`, '访问码弹窗')
  const boxText = await evaluate(`document.querySelector('.el-message-box').innerText.replace(/\\s+/g, ' ').trim()`)
  const code = (boxText.match(/\b\d{6}\b/) || [])[0] || ''
  let codeOk = false
  let codeDetail = '无访问码'
  if (code) {
    try {
      const r = await publicJson(`/api/public/report/code/${code}`)
      const count = r.data?.report?.subjectResults?.length || 0
      codeOk = r.code === '200' && !!r.data?.studentName && count > 0
      codeDetail = `code=${r.code} 学生=${r.data?.studentName || '无'} 学科数=${count}`
    } catch (err) {
      codeDetail = '公开接口异常: ' + err.message
    }
  }
  record('点击「访问码」', !!code && codeOk, `弹窗:${boxText.slice(0, 60)} 码:${code || '无'} | ${codeDetail}`)
  await click('知道了')
  await sleep(400)

  // 5. 点击「打印 / PDF」
  await evaluate(`window.__printCalls = 0; window.print = () => { window.__printCalls++ };`)
  await click('打印 / PDF')
  await sleep(600)
  const printed = await evaluate('window.__printCalls')
  record('点击「打印 / PDF」', printed === 1, `window.print 调用 ${printed} 次`)

  // 6. 切换周期分段，点击后不等待即高频采样加载态
  await mouseClick('季报')
  const samples = []
  for (let i = 0; i < 90; i++) {
    try {
      const s = await evaluate(`(() => {
        const btns = [...document.querySelectorAll('.toolbar-actions .el-button')];
        const mask = document.querySelector('.report-body .el-loading-mask');
        return {
          mask: !!mask,
          maskCoversToolbar: !!document.querySelector('.report-toolbar .el-loading-mask'),
          n: btns.length,
          disabled: btns.filter(b => b.disabled).length,
          hero: !!document.querySelector('.report-hero'),
        };
      })()`)
      if (s) samples.push(s)
    } catch { /* 导航中上下文失效 */ }
    await sleep(15)
  }
  const loadingSamples = samples.filter(s => s.mask)
  const greyedSamples = loadingSamples.filter(s => s.n === 4 && s.disabled === 4)
  const leaked = samples.some(s => s.maskCoversToolbar)
  const restored = samples.some(s => !s.mask && s.n === 4 && s.disabled === 0 && s.hero)
  record('加载遮罩不覆盖工具栏', loadingSamples.length > 0 && !leaked,
    `采到遮罩 ${loadingSamples.length} 帧，遮罩进入工具栏=${leaked}`)
  record('加载中按钮置灰', greyedSamples.length > 0,
    `加载帧 ${loadingSamples.length} 个，其中四按钮全禁用 ${greyedSamples.length} 个（共采样 ${samples.length} 帧）`)
  record('加载中按钮保持挂载', loadingSamples.length > 0 && loadingSamples.every(s => s.n === 4),
    `加载帧按钮数集合=${[...new Set(loadingSamples.map(s => s.n))].join(',') || '无'}`)
  record('加载结束按钮恢复', restored, '遮罩消失后四按钮恢复可点且报告已渲染')
  await waitFor(`location.search.includes('period=quarter')`, '切到季报')
  await sleep(1500)
  const quarterHero = await evaluate(`document.querySelector('.hero-eyebrow')?.innerText.trim() || ''`)
  record('点击「季报」', /季/.test(quarterHero), quarterHero)
  await click('月报')
  await waitFor(`location.search.includes('period=month')`, '切回月报')
  await sleep(1200)
  const monthHero = await evaluate(`document.querySelector('.hero-eyebrow')?.innerText.trim() || ''`)
  record('点击「月报」', /月报/.test(monthHero), monthHero)

  const realErrors = consoleErrors.filter(e => e && !/favicon|DevTools|Download the Vue/.test(e))
  record('控制台错误', realErrors.length === 0, realErrors.slice(0, 3).join(' || ') || '无')

  const failed = results.filter(r => !r.ok)
  console.log('SUMMARY ' + JSON.stringify({ total: results.length, failed: failed.length }))
  ws.close()
}

main()
  .then(() => process.exit(results.some(r => !r.ok) ? 1 : 0))
  .catch(err => {
    console.log('FATAL | ' + (err && err.message))
    process.exit(2)
  })
