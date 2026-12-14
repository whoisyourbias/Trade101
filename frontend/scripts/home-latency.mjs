import assert from 'node:assert/strict'
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { createServer, get } from 'node:http'
import { join } from 'node:path'
import { chromium } from 'playwright-core'

const [, , port, dir, clockPort] = process.argv
const output = (name) => join(dir, name)
const pass = (success, total) => total > 0 && success / total >= 0.95
assert(pass(950, 1000) && !pass(949, 1000))
function measure(line, sample) {
  const [price, code, at] = line.split(' ')
  const time =
    Date.parse(at) + ((Number('0.' + (at.split('.')[1]?.replace('Z', '') ?? '0')) * 1000) % 1)
  const visible = sample.visible
    .findLast((v) => v.time <= time)
    ?.codes.split(',')
    .includes(code)
  const tick = sample.received[price]
  if (tick) assert.equal(tick.stockCode, code)
  const matches = tick?.observedAt === at
  return {
    price: +price,
    at,
    code,
    visible,
    arrival: matches ? tick.time - time : null,
    display: matches && sample.paint[price] !== undefined ? sample.paint[price] - time : null,
  }
}
function round(rows) {
  const shown = rows.filter((r) => r.visible)
  const painted = shown.filter((r) => r.display !== null)
  const onTime = painted.filter((r) => r.display >= 0 && r.display <= 1000).length
  return {
    received: rows.length,
    total: shown.length,
    displayed: painted.length,
    onTime,
    late: painted.length - onTime,
    missing: shown.length - painted.length,
  }
}

// 체결과 DOM이 같은 잘못된 시각을 보여도 서버 원장 기준으로 미표시다.
const at = '2026-12-14T01:00:00.000000001Z'
const time = Date.parse(at)
const observed = {
  visible: [{ time: time - 1, codes: '005930' }],
  received: {
    70000: { stockCode: '005930', observedAt: '2026-12-14T01:00:00.000000002Z', time: time + 10 },
  },
  paint: { 70000: time + 30 },
}
const mismatch = measure('70000 005930 ' + at, observed)
assert.deepEqual(round([mismatch]), {
  received: 1,
  total: 1,
  displayed: 0,
  onTime: 0,
  late: 0,
  missing: 1,
})
observed.received[70000].observedAt = at
assert.equal(round([measure('70000 005930 ' + at, observed)]).onTime, 1)
const rankedAt = new Date().toISOString()
const items = Array.from({ length: 20 }, (_, i) => ({
  rank: i + 1,
  stockName: '종목 ' + (i + 1),
  stockCode: String(i + 1).padStart(6, '0'),
  currentPrice: null,
  changeAmount: null,
  changeRatePercent: null,
  quoteCheckedAt: null,
  quoteStatus: 'PENDING',
}))
// 순위와 로그인 응답만 고정하고 스트림은 실제 테스트 서버에 연결한다.
const server = createServer((req, res) => {
  if (req.url === '/api/sse/public') {
    const upstream = get('http://127.0.0.1:' + port + req.url, (response) => {
      res.writeHead(response.statusCode, { 'content-type': 'text/event-stream' })
      response.pipe(res)
    })
    upstream.on('error', () => res.destroy())
    res.on('close', () => upstream.destroy())
    return
  }
  if (req.url.startsWith('/api/')) {
    if (req.url.includes('popular') && existsSync(output('ranking'))) {
      items[0] = { ...items[0], stockCode: '000021', stockName: '종목 21' }
    }
    res.setHeader('Content-Type', 'application/json')
    res.end(
      JSON.stringify({
        success: true,
        data: req.url.includes('popular')
          ? { items, rankedAt, rankingStatus: 'FRESH' }
          : { authenticated: false },
      }),
    )
    return
  }
  const path = req.url === '/' ? '/index.html' : req.url
  if (!/^\/[\w./-]+$/.test(path) || path.includes('..')) return res.writeHead(404).end()
  try {
    const bytes = readFileSync('dist' + path)
    res.setHeader(
      'Content-Type',
      path.endsWith('.js') ? 'text/javascript' : path.endsWith('.css') ? 'text/css' : 'text/html',
    )
    res.end(bytes)
  } catch {
    res.writeHead(404).end()
  }
})
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
let browser
try {
  browser = await chromium.launch({ channel: 'chrome', headless: true })
  const page = await browser.newPage({ viewport: { width: 1280, height: 820 } })
  // 왕복 시간이 가장 짧은 표본의 중간 시각과 JVM 시각을 비교한다.
  const browserTime = () => page.evaluate(() => performance.timeOrigin + performance.now())
  const clock = async () => {
    const samples = []
    for (let i = 0; i < 5; i++) {
      const start = await browserTime()
      const now = Number(await (await fetch('http://127.0.0.1:' + clockPort + '/clock')).text())
      const end = await browserTime()
      samples.push({ rtt: end - start, offset: (start + end) / 2 - now })
    }
    const best = samples.sort((a, b) => a.rtt - b.rtt)[0]
    assert(best.rtt < 10)
    return best.offset
  }
  const before = await clock()
  await page.addInitScript(() => {
    const record = (window.sample = {
      received: {},
      paint: {},
      visible: [],
      statuses: [],
      ready: false,
    })
    window.EventSource = class extends EventSource {
      constructor(...args) {
        super(...args)
        this.addEventListener('subscription-delay', (e) => {
          record.ready = JSON.parse(e.data).stockCodes.length === 0
        })
        this.addEventListener('realtime-status', (e) =>
          record.statuses.push(JSON.parse(e.data).status),
        )
        this.addEventListener('stock-trade', (e) => {
          const data = JSON.parse(e.data)
          record.received[data.currentPrice] ??= {
            ...data,
            time: performance.timeOrigin + performance.now(),
          }
        })
      }
    }
    let previous = new Set()
    function frame() {
      const current = new Set(),
        visible = []
      for (const row of document.querySelectorAll('tbody tr')) {
        const cell = row.querySelector('.price')
        const box = cell.getBoundingClientRect()
        if (box.bottom > innerHeight || box.top < 0 || document.hidden) continue
        const code = row.querySelector('th small').textContent.trim()
        visible.push(code)
        const value = Number(cell.textContent.replace(/[^0-9]/g, ''))
        const data = record.received[value]
        if (
          !data ||
          data.stockCode !== code ||
          row.querySelector('time')?.dateTime !== data.observedAt ||
          !row.textContent.includes('-50원') ||
          !row.textContent.includes('-0.24%')
        )
          continue
        current.add(value)
        if (previous.has(value)) record.paint[value] ??= performance.timeOrigin + performance.now()
      }
      const codes = visible.join(',')
      if (record.visible.at(-1)?.codes !== codes)
        record.visible.push({ time: performance.timeOrigin + performance.now(), codes })
      previous = current
      requestAnimationFrame(frame)
    }
    requestAnimationFrame(frame)
  })
  await page.goto('http://127.0.0.1:' + server.address().port, { waitUntil: 'domcontentloaded' })
  await page.waitForFunction(
    () => window.sample.ready && window.sample.visible.at(-1)?.codes.split(',').length >= 5,
  )
  writeFileSync(output('ready'), 'ready')
  const capture = async (name) => page.screenshot({ path: output(name + '.png') })
  await page.waitForFunction(() => Object.keys(window.sample.paint).length > 5)
  await capture('first')
  const search = page.getByRole('searchbox')
  await page.waitForFunction(() => window.sample.received[71099], null, { timeout: 150000 })
  await page.locator('tbody tr').last().scrollIntoViewIfNeeded()
  await page.waitForFunction(() => window.sample.paint[71099])
  await capture('scroll')
  await search.fill('000020')
  await page.waitForFunction(() => window.sample.visible.at(-1).codes === '000020')
  writeFileSync(output('filtered'), 'ready')
  await page.waitForFunction(() => window.sample.received[71119])
  await search.fill('')
  await page.waitForFunction(() => window.sample.paint[71119])
  await capture('restored')
  const restored = await page.evaluate(() =>
    [...document.querySelectorAll('tbody tr')].map((row) => ({
      at: row.querySelector('time')?.dateTime,
      price: row.querySelector('.price').innerText,
    })),
  )
  writeFileSync(output('restored'), 'ready')
  await page.waitForFunction(() => window.sample.paint[71209])
  await capture('focus')
  await page.waitForFunction(() => window.sample.visible.at(-1).codes.includes('000021'), null, {
    timeout: 42000,
  })
  writeFileSync(output('switched'), 'ready')
  let raw = ''
  for await (const chunk of process.stdin) raw += chunk
  const [serverTime, ...lines] = raw.trim().split('\n')
  const transportDelay = Date.now() - Number(serverTime)
  const after = await clock()
  const sample = await page.evaluate(() => window.sample)
  await capture('last')
  const records = lines.map((line) => measure(line, sample))
  const target = records.filter((r) => r.price < 71000 && r.visible)
  const extra = records.filter((r) => r.price >= 71000 && r.price < 71100)
  const times = extra
    .map((r) => r.arrival)
    .filter((n) => n !== null)
    .sort((a, b) => a - b)
  const normal = round(target)
  const successful = normal.onTime
  const durations = target
    .map((r) => r.display)
    .filter((n) => n !== null)
    .sort((a, b) => a - b)
  const summary = {
    statuses: sample.statuses,
    rounds: {
      normal,
      focus: round(records.filter((r) => r.price >= 71200 && r.price < 71300)),
      reconnect: round(records.filter((r) => r.price >= 71300 && r.price < 71400)),
      ranking: round(records.filter((r) => r.price >= 71400)),
    },
    chrome: browser.version(),
    clock: [before, after],
    transportDelay,
    total: target.length,
    successful,
    missing: target.length - durations.length,
    late: durations.filter((n) => n > 1000).length,
    p95: durations[Math.ceil(0.95 * durations.length) - 1],
    maximum: durations.at(-1),
    arrivalCount: times.length,
    arrivalMissing: extra.length - times.length,
    arrivalP95: times[Math.ceil(0.95 * times.length) - 1],
  }
  writeFileSync(
    output('results.json'),
    JSON.stringify({ summary, records, visible: sample.visible }, null, 2),
  )
  console.log(summary)
  assert.equal(target.length, 1000)
  assert(pass(successful, target.length))
  assert(Math.abs(before) < 5 && Math.abs(after) < 5 && transportDelay >= 0 && durations[0] >= 0)
  assert(
    records.every(
      (r) => (r.arrival === null || r.arrival >= 0) && (r.display === null || r.display >= 0),
    ),
  )
  assert.equal(times.length, 100)
  const burst = records.filter((r) => r.price >= 71100 && r.price < 71200)
  assert(burst.every((r) => !r.visible && r.arrival !== null))
  assert(!records.find((r) => r.price === 71099).visible)
  for (const price of [71099, 71119]) {
    const row = restored[price === 71099 ? 19 : 0]
    assert.equal(row.at, records.find((r) => r.price === price).at)
    assert.equal(row.price, price.toLocaleString('en-US') + '원')
  }
  assert(sample.statuses.includes('RECOVERING') && sample.statuses.at(-1) === 'READY')
  assert.equal(summary.rounds.reconnect.total, 20)
  assert.equal(summary.rounds.ranking.total, 20)
  assert.equal(summary.rounds.focus.total, 10)
  assert(
    records.filter((r) => r.price >= 71200 && r.price < 71210).every((r) => r.arrival !== null),
  )
  assert(sample.paint[71419] && sample.paint[71319])
  console.log('burst received', burst.length, 'scroll and filter restored')
} finally {
  await browser?.close()
  server.closeAllConnections()
  server.close()
}
