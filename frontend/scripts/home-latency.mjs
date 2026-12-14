import assert from 'node:assert/strict'
import { readFileSync, writeFileSync } from 'node:fs'
import { createServer, get } from 'node:http'
import { join } from 'node:path'
import { chromium } from 'playwright-core'

const [, , port, dir] = process.argv
const output = (name) => join(dir, name)
const pass = (success, total) => total > 0 && success / total >= 0.95
assert(pass(950, 1000) && !pass(949, 1000))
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
  const clock = () => page.evaluate(() => performance.timeOrigin + performance.now() - Date.now())
  const before = await clock()
  await page.addInitScript(() => {
    const record = (window.sample = { received: {}, paint: {}, visible: [], ready: false })
    window.EventSource = class extends EventSource {
      constructor(...args) {
        super(...args)
        this.addEventListener('subscription-delay', (e) => {
          record.ready = JSON.parse(e.data).stockCodes.length === 0
        })
        this.addEventListener('stock-trade', (e) => {
          const data = JSON.parse(e.data)
          record.received[data.currentPrice] = {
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
  let raw = ''
  for await (const chunk of process.stdin) raw += chunk
  const [serverTime, ...lines] = raw.trim().split('\n')
  const transportDelay = Date.now() - Number(serverTime)
  const after = await clock()
  const sample = await page.evaluate(() => window.sample)
  await capture('last')
  const records = lines.map((line) => {
    const [price, at] = line.split(' ')
    const time =
      Date.parse(at) + ((Number('0.' + (at.split('.')[1]?.replace('Z', '') ?? '0')) * 1000) % 1)
    const code = items[+price >= 71100 ? 0 : (+price - 70000) % (+price < 71000 ? 5 : 20)].stockCode
    const visible = sample.visible
      .findLast((v) => v.time <= time)
      ?.codes.split(',')
      .includes(code)
    const tick = sample.received[price]
    return {
      price: +price,
      at,
      code,
      visible,
      arrival: tick?.observedAt === at ? tick.time - time : null,
      display: sample.paint[price] !== undefined ? sample.paint[price] - time : null,
    }
  })
  const target = records.filter((r) => r.price < 71000 && r.visible)
  const extra = records.filter((r) => r.price >= 71000 && r.price < 71100)
  const times = extra
    .map((r) => r.arrival)
    .filter((n) => n !== null)
    .sort((a, b) => a - b)
  const successful = target.filter(
    (r) => r.display !== null && r.display >= 0 && r.display <= 1000,
  ).length
  const durations = target
    .map((r) => r.display)
    .filter((n) => n !== null)
    .sort((a, b) => a - b)
  const summary = {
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
  assert.equal(times.length, 100)
  const burst = records.filter((r) => r.price >= 71100)
  assert(burst.every((r) => !r.visible && r.arrival !== null))
  assert(!records.find((r) => r.price === 71099).visible)
  await search.fill('')
  await page.waitForFunction(() => window.sample.paint[71119])
  await capture('restored')
  for (const price of [71099, 71119]) {
    const row = page.locator('tbody tr').filter({ hasText: sample.received[price].stockCode })
    assert.equal(
      await row.locator('time').getAttribute('datetime'),
      records.find((r) => r.price === price).at,
    )
    assert.equal(await row.locator('.price').innerText(), price.toLocaleString('en-US') + '원')
  }
  console.log('burst received', burst.length, 'scroll and filter restored')
} finally {
  await browser?.close()
  server.closeAllConnections()
  server.close()
}
