import assert from 'node:assert/strict'
import { createReadStream } from 'node:fs'
import { createServer, request } from 'node:http'
import { extname } from 'node:path'
import { chromium } from 'playwright-core'

const backend = new URL('http://127.0.0.1:' + process.argv[2])
const dist = new URL('../dist/', import.meta.url)
const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml' }
const server = createServer((incoming, response) => {
  const url = new URL(incoming.url, backend)
  if (url.pathname === '/api/auth/session' || url.pathname === '/api/auth/csrf') {
    const data = url.pathname.endsWith('/csrf')
      ? { token: 'browser-test', headerName: 'X-CSRF-TOKEN' }
      : { authenticated: true, memberId: '7', kiwoomConnectionStatus: 'CONNECTED' }
    response.writeHead(200, { 'Content-Type': 'application/json' })
    response.end(JSON.stringify({ success: true, data }))
    return
  }
  if (url.pathname.startsWith('/api/') || url.pathname.startsWith('/test/')) {
    if (url.pathname === '/api/stocks/detail-subscription') url.pathname = '/test/stock-detail/selection'
    const upstream = request(url, {
      method: incoming.method,
      headers: { ...incoming.headers, host: backend.host, 'X-Detail-Test': 'allowed' },
    }, (result) => {
      response.writeHead(result.statusCode, result.headers)
      result.pipe(response)
    })
    upstream.on('error', () => response.destroy())
    response.on('close', () => upstream.destroy())
    incoming.pipe(upstream)
    return
  }
  const path = url.pathname.startsWith('/assets/') ? url.pathname.slice(1) : 'index.html'
  const file = createReadStream(new URL(path, dist))
  response.setHeader('Content-Type', types[extname(path)] ?? 'application/octet-stream')
  file.on('error', () => { response.writeHead(404); response.end() })
  file.pipe(response)
})

await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
const origin = 'http://127.0.0.1:' + server.address().port
let browser

try {
  browser = await chromium.launch({ channel: 'chrome', headless: true })
  const page = await browser.newPage()
  await page.addInitScript(() => {
    const fetchOriginal = window.fetch.bind(window)
    window.detailFrames = []
    window.fetch = async (...args) => {
      const response = await fetchOriginal(...args)
      if (!String(args[0]).startsWith('/api/sse/member?') || !response.ok) return response
      const decoder = new TextDecoder()
      const encoder = new TextEncoder()
      let pending = ''
      const body = response.body.pipeThrough(new TransformStream({
        start(controller) {
          window.injectDetail = (event, data) => {
            controller.enqueue(encoder.encode('event: ' + event + '\ndata: ' + JSON.stringify(data) + '\n\n'))
          }
        },
        transform(chunk, controller) {
          pending += decoder.decode(chunk, { stream: true }).replaceAll('\r', '')
          let end
          while ((end = pending.indexOf('\n\n')) >= 0) {
            const frame = pending.slice(0, end)
            pending = pending.slice(end + 2)
            const event = /^event: (.+)$/m.exec(frame)?.[1]
            const data = /^data: (.+)$/m.exec(frame)?.[1]
            if (event?.startsWith('stock-detail-') && data) {
              window.detailFrames.push({ event, data: JSON.parse(data), httpAt: performance.now() })
            }
          }
          controller.enqueue(chunk)
        },
      }))
      return new Response(body, { status: response.status, headers: response.headers })
    }
  })

  const a = '005930'
  const b = '000660'
  const navigate = code => page.evaluate(
    code => document.querySelector('#app').__vue_app__.config.globalProperties.$router.push('/stocks/' + code), code,
  )
  async function chartStep(step, price) {
    const response = await fetch(origin + '/test/stock-detail/chart?step=' + step + '&price=' + price, { method: 'POST' })
    assert.ok(response.ok, step + ' failed: ' + await response.text())
  }
  async function displayed(event, code, selection, price) {
    return (await page.waitForFunction(({ event, code, selection, price }) => {
      const frame = window.detailFrames.findLast(frame => frame.event === event
        && frame.data.stockCode === code && frame.data.selectionVersion === selection
        && (price === undefined || frame.data.bar?.close === price))
      if (!frame) return null
      const chartTime = document.querySelector('.chart-section time')?.dateTime
      const quote = document.querySelector('.quote strong')?.textContent
      const close = document.querySelectorAll('.inspection dd')[3]?.textContent
      if (chartTime !== frame.data.observedAt || quote !== (code === '005930' ? '65,000원' : '95,000원')) return null
      if (price !== undefined && close !== new Intl.NumberFormat('ko-KR').format(price) + '원') return null
      return { httpAt: frame.httpAt, displayAt: performance.now() }
    }, { event, code, selection, price }, { timeout: 10000 })).jsonValue()
  }
  const quote = page.locator('.quote strong')
  const quoteTime = page.locator('.quote time')
  const close = page.locator('.inspection dd').nth(3)

  await page.goto(origin + '/stocks/' + a)
  await displayed('stock-detail-chart-complete', a, 1)
  await navigate(b)
  await displayed('stock-detail-chart-complete', b, 2)
  await navigate(a)
  await displayed('stock-detail-chart-complete', a, 3)
  const current = await page.evaluate(() => window.detailFrames.findLast(frame =>
    frame.event === 'stock-detail-sync' && frame.data.selectionVersion === 3).data)
  const selection = { streamEpoch: current.streamEpoch, selectionVersion: 3, stockCode: a, interval: 'DAY', rangeMonths: 1 }
  for (const [method, data] of [['PUT', selection], ['DELETE', { streamEpoch: current.streamEpoch, selectionVersion: 1 }]]) {
    const response = await fetch(origin + '/api/stocks/detail-subscription', {
      method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data),
    })
    assert.ok(response.ok, method + ' failed: ' + await response.text())
  }
  const injected = await page.evaluate(() => {
    window.staleDisplays = 0
    new MutationObserver(() => {
      if (document.querySelector('.stock-detail').textContent.includes('999,999원')) window.staleDisplays++
    }).observe(document.querySelector('.stock-detail'), { subtree: true, characterData: true, childList: true })
    let count = 0
    for (const version of [1, 2]) {
      const frames = window.detailFrames.filter(frame => frame.data.selectionVersion === version)
      for (const { event, data } of frames) {
        if (event === 'stock-detail-quote') {
          count++
          window.injectDetail(event, { ...data, currentPrice: 999999 })
        } else if (event === 'stock-detail-chart-part') {
          count++
          window.injectDetail(event, { ...data, bars: data.bars.map(bar => ({ ...bar, close: 999999 })) })
        } else {
          window.injectDetail(event, data)
        }
      }
    }
    return count
  })
  assert.equal(injected, 4)
  const before = await quoteTime.getAttribute('datetime')
  await chartStep('failure', 0)
  await page.getByText('차트를 확인할 수 없습니다.').waitFor()
  assert.equal(await quote.textContent(), '65,000원')
  assert.equal(await quoteTime.getAttribute('datetime'), before)
  assert.equal(await close.textContent(), '65,000원')
  assert.equal(await page.evaluate(() => window.staleDisplays), 0)
  await chartStep('prepare', 65600)
  await page.getByRole('button', { name: '다시 시도', exact: true }).click()
  await displayed('stock-detail-chart-complete', a, 4)
  assert.equal(await quoteTime.getAttribute('datetime'), before)
  assert.equal(await close.textContent(), '65,600원')
  assert.equal(await page.getByText('차트를 확인할 수 없습니다.').count(), 0)
  console.log('STOCK_DETAIL_BROWSER_CONVERGENCE A→B→A delayed quotes/charts discarded; chart-only failure recovered')

  const samples = { initial: [], triggered: [], quiet: [] }
  async function measure(kind, waitMs, action, event, code, selection, price) {
    const startedAt = await page.evaluate(() => performance.now())
    await action()
    const { httpAt, displayAt } = await displayed(event, code, selection, price)
    samples[kind].push({ http: waitMs + httpAt - startedAt, display: waitMs + displayAt - startedAt, dom: displayAt - httpAt })
  }
  for (let trial = 1; trial <= 20; trial++) {
    const code = trial % 2 ? b : a
    const selection = trial + 4
    await measure('initial', 0, () => navigate(code), 'stock-detail-chart-complete', code, selection)
  }
  for (let trial = 1; trial <= 20; trial++) {
    const price = 66000 + trial * 3
    await measure('triggered', 15000, () => chartStep('triggered', price), 'stock-detail-chart-upsert', a, 24, price)
    await measure('quiet', 60000, () => chartStep('quiet', price + 1), 'stock-detail-chart-upsert', a, 24, price + 1)
  }
  function p95(rows, field) {
    return Math.ceil(rows.map(row => row[field]).sort((a, b) => a - b)[Math.ceil(rows.length * 0.95) - 1])
  }
  for (const [kind, target] of Object.entries({ initial: 10000, triggered: 25000, quiet: 70000 })) {
    const rows = samples[kind]
    const display = p95(rows, 'display')
    console.log('STOCK_DETAIL_BROWSER_P95', kind, 'samples=' + rows.length,
      'http=' + p95(rows, 'http'), 'dom=' + p95(rows, 'dom'), 'display=' + display)
    assert.ok(display <= target)
  }
} finally {
  await browser?.close()
  server.closeAllConnections()
  server.close()
}
