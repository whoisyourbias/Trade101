import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { chromium } from 'playwright-core'

const epoch = 'a1111111-1111-4111-8111-111111111111'
const names = { '005930': '삼성전자', '0015G0': '테스트 종목' }
const observedAt = new Date().toISOString()
const posts = []
const memberStreams = new Set()
let delayedOrder
let delayOrder = false

function json(response, data) {
  response.writeHead(200, { 'Content-Type': 'application/json' })
  response.end(JSON.stringify({ success: true, data, error: null }))
}

function event(response, name, data) {
  response.write('event: ' + name + '\ndata: ' + JSON.stringify(data) + '\n\n')
}

async function readBody(request) {
  const chunks = []
  for await (const chunk of request) chunks.push(chunk)
  return JSON.parse(Buffer.concat(chunks).toString())
}

const server = createServer(async (request, response) => {
  const path = new URL(request.url, 'http://localhost').pathname
  if (path === '/api/auth/session') {
    return json(response, { authenticated: true, memberId: '7', kiwoomConnectionStatus: 'CONNECTED' })
  }
  if (path === '/api/auth/csrf') {
    return json(response, { token: 'test-csrf', headerName: 'X-CSRF-TOKEN' })
  }
  if (path === '/api/sse/member' || path === '/api/sse/public') {
    response.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache' })
    if (path.endsWith('/member')) {
      memberStreams.add(response)
      response.on('close', () => memberStreams.delete(response))
      event(response, 'stock-detail-stream', { streamEpoch: epoch })
    }
    event(response, 'realtime-status', { status: 'READY' })
    return
  }
  if (path === '/api/stocks/popular') {
    return json(response, {
      rankedAt: observedAt, rankingStatus: 'FRESH',
      items: Object.entries(names).map(([stockCode, stockName], index) => ({
        stockCode, stockName, rank: index + 1, currentPrice: 50000, changeAmount: 0,
        changeRatePercent: 0, quoteCheckedAt: observedAt, quoteStatus: 'AVAILABLE',
      })),
    })
  }
  if (path === '/api/stocks/detail-subscription') {
    const selection = await readBody(request)
    if (request.method === 'PUT') {
      const envelope = { ...selection, syncVersion: 1 }
      for (const stream of memberStreams) {
        event(stream, 'stock-detail-sync', envelope)
        event(stream, 'stock-detail-quote', {
          ...envelope, stockName: names[selection.stockCode], currentPrice: 50000,
          changeAmount: 0, changeRatePercent: 0, observedAt,
        })
        const chart = { ...envelope, snapshotId: 'test', chartRevision: 1, partCount: 1 }
        event(stream, 'stock-detail-chart-part', {
          ...chart, partIndex: 0, bars: [{
            startDate: '2026-12-18', endDate: '2026-12-18', open: 50000, high: 51000,
            low: 49000, close: 50000, volume: 100, status: 'FINAL',
          }],
        })
        event(stream, 'stock-detail-chart-complete', { ...chart, barCount: 1, observedAt })
      }
    }
    return json(response, { selectionVersion: selection.selectionVersion })
  }
  if (path === '/api/me/orders/buy' || path === '/api/me/orders/sell') {
    posts.push({ path, body: await readBody(request), headers: request.headers })
    if (delayOrder) {
      delayedOrder = () => json(response, { status: 'ACCEPTED', orderNumber: '0000999' })
      return
    }
    return json(response, { status: 'ACCEPTED', orderNumber: '0000123' })
  }
  if (path.startsWith('/api/')) return response.writeHead(404).end()
  // 빌드 결과와 제어된 응답만 제공한다.
  const file = path.startsWith('/assets/') || path.endsWith('.svg') || path.endsWith('.ico') ? path : '/index.html'
  try {
    const body = await readFile('dist' + file)
    const contentType = file.endsWith('.js') ? 'text/javascript' : file.endsWith('.css') ? 'text/css'
      : file.endsWith('.svg') ? 'image/svg+xml' : 'text/html'
    response.writeHead(200, { 'Content-Type': contentType })
    response.end(body)
  } catch {
    response.writeHead(404).end()
  }
})

await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
const origin = 'http://127.0.0.1:' + server.address().port
let browser
try {
  browser = await chromium.launch({ channel: 'chrome', headless: true })
  for (const viewport of [{ width: 1280, height: 900 }, { width: 390, height: 844 }]) {
    const page = await browser.newPage({ viewport })
    await page.goto(origin + '/stocks/005930')
    await page.getByRole('heading', { name: '삼성전자' }).waitFor()
    const mobile = viewport.width < 560
    await page.getByRole('button', { name: mobile ? '매도' : '매수', exact: true }).click()
    const panel = page.getByRole('region', { name: '주문 패널' })
    const chart = page.getByRole('region', { name: '가격 차트' })
    assert(await chart.isVisible())
    const panelBounds = await panel.boundingBox()
    const chartBounds = await chart.boundingBox()
    assert(panelBounds.x >= 0 && panelBounds.x + panelBounds.width <= viewport.width)
    assert(chartBounds.y >= panelBounds.y + panelBounds.height)
    if (mobile) await panel.getByRole('button', { name: '시장가' }).click()
    await panel.getByLabel('수량 (주)').fill('3')
    if (!mobile) await panel.getByLabel('가격 (원)').fill('50000')
    await panel.getByRole('button', { name: '주문 확인' }).click()
    assert((await panel.innerText()).includes(mobile ? '시장가' : '50,000원'))
    await panel.getByRole('button', { name: '최종 제출' }).click()
    await panel.getByText('0000123', { exact: true }).waitFor()
    const order = posts[posts.length - 1]
    assert.equal(order.path, mobile ? '/api/me/orders/sell' : '/api/me/orders/buy')
    assert.deepEqual(order.body, mobile
      ? { stockCode: '005930', quantity: 3, orderType: 'MARKET' }
      : { stockCode: '005930', quantity: 3, orderType: 'LIMIT', price: 50000 })
    assert.equal(order.headers['x-csrf-token'], 'test-csrf')
    assert.match(order.headers['idempotency-key'], /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i)
    await panel.getByRole('button', { name: '닫기' }).click()
    assert.equal(await panel.count(), 0)
    await page.close()
    console.log(viewport.width + 'px: panel, chart and accepted order passed')
  }

  const page = await browser.newPage({ viewport: { width: 1280, height: 900 } })
  await page.goto(origin + '/stocks/005930')
  await page.getByRole('heading', { name: '삼성전자' }).waitFor()
  await page.getByRole('button', { name: '매수', exact: true }).click()
  const panel = page.getByRole('region', { name: '주문 패널' })
  await panel.getByRole('button', { name: '시장가' }).click()
  await panel.getByLabel('수량 (주)').fill('1')
  await panel.getByRole('button', { name: '주문 확인' }).click()
  delayOrder = true
  const before = posts.length
  const sent = page.waitForRequest(request => request.url().endsWith('/api/me/orders/buy'))
  await panel.getByRole('button', { name: '최종 제출' }).evaluate(button => {
    button.click()
    button.click()
  })
  await sent
  await panel.getByText('주문 응답을 기다리는 중입니다.').waitFor()
  assert(await panel.getByRole('button', { name: '최종 제출' }).isDisabled())
  assert(await page.getByRole('button', { name: '매도', exact: true }).isDisabled())
  await page.getByRole('link', { name: /인기 종목으로 돌아가기/ }).click()
  await page.getByRole('link', { name: '테스트 종목' }).click()
  await page.getByRole('heading', { name: '테스트 종목' }).waitFor()
  await page.getByRole('button', { name: '매도', exact: true }).click()
  const response = page.waitForResponse(item => item.url().endsWith('/api/me/orders/buy'))
  delayedOrder()
  await response
  assert.equal(await panel.getByLabel('수량 (주)').inputValue(), '')
  assert(!(await panel.innerText()).includes('0000999'))
  assert.equal(posts.length, before + 1)
  assert.equal('price' in posts[posts.length - 1].body, false)
  console.log('Delayed response and stock navigation passed')
  await page.close()
} finally {
  await browser?.close()
  server.closeAllConnections()
  server.close()
}
