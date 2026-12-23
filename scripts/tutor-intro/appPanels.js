import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'
import { loadImage } from '@napi-rs/canvas'

// 프론트엔드와 같은 Vite 및 Vue 플러그인을 사용한다. 로그인이나 주문 API에는 연결하지 않는다.
const root = fileURLToPath(new URL('../../frontend/', import.meta.url))
const app = createRequire(new URL('../../frontend/package.json', import.meta.url))
const { createServer } = app('vite')
const vue = app('@vitejs/plugin-vue').default
const { chromium } = app('playwright-core')
const entry = '/tutor-panels.js'
const componentSource = `
  import {createApp, nextTick} from 'vue'
  import '/src/assets/main.css'
  import Order from '/src/views/tutor/TutorOrderForm.vue'
  import Material from '/src/views/tutor/materials/MaterialTable.vue'
  import CandleChart from '/src/views/tutor/materials/CandleChart.vue'
  import AssetGraph from '/src/views/tutor/materials/AssetGraph.vue'
  import Portfolio from '/src/views/tutor/TutorPortfolio.vue'
  const components = { order: Order, material: Material, CandleChart, AssetGraph, portfolio: Portfolio }
  let instance
  window.showPanel = async ({kind,props}) => {
    instance?.unmount()
    instance = createApp(components[kind], props)
    instance.mount('#panel')
    await nextTick()
    await document.fonts.ready
  }
`

export async function capturePanels(prepare) {
  const server = await createServer({
    configFile: false,
    cacheDir: fileURLToPath(new URL('.local/vite', import.meta.url)),
    root,
    logLevel: 'error',
    resolve: { alias: { '@': root + 'src' } },
    plugins: [
      vue(),
      {
        name: 'tutor-intro-panels',
        resolveId(id) {
          if (id === entry) return entry
        },
        load(id) {
          if (id === entry) return componentSource
        },
      },
    ],
    server: { host: '127.0.0.1', port: 0, hmr: false },
  })
  let browser
  try {
    await server.listen()
    browser = await chromium.launch({ channel: 'chrome', headless: true })
    const page = await browser.newPage({
      viewport: { width: 480, height: 820 },
      deviceScaleFactor: 2,
    })
    page.setDefaultTimeout(10000)
    page.on('pageerror', (err) => console.error(err))
    const url = server.resolvedUrls.local[0]
    await page.route('**/intro.html', (route) =>
      route.fulfill({
        contentType: 'text/html',
        body:
          '<!doctype html><html lang="ko"><meta charset="utf-8"><body style="background:white"><div id="panel"></div><script type="module" src="' +
          entry +
          '"></script></body></html>',
      }),
    )
    await page.goto(url + 'intro.html')
    await page.waitForFunction(() => window.showPanel)
    const panel = page.locator('#panel')
    async function show(kind, props, width) {
      await panel.evaluate((el, w) => (el.style.width = w + 'px'), width)
      await page.evaluate((data) => window.showPanel(data), { kind, props })
    }
    async function capture(focus) {
      await page.mouse.move(477, 800)
      await panel.evaluate((el) => {
        const scroller = el.querySelector('.table-scroll')
        if (scroller?.scrollWidth > scroller?.clientWidth) {
          el.style.width = scroller.scrollWidth + 'px'
        }
      })
      const bounds = await panel.boundingBox()
      const anchors = await panel
        .locator('[data-test], [data-action], th, td')
        .evaluateAll((nodes) =>
          Object.fromEntries(
            nodes.map((el, i) => {
              const { x, y, width, height } = el.getBoundingClientRect()
              return [
                el.dataset.test ?? el.dataset.action ?? el.localName + i,
                { x: x + width * 0.65, y: y + height * 0.5, left: x, top: y, width, height },
              ]
            }),
          ),
        )
      if (bounds.width > 480 || (await panel.evaluate((el) => el.scrollWidth > el.clientWidth)))
        throw new Error('패널 가로 넘침')
      const target = focus == null ? null : await panel.evaluate(findTarget, focus)
      if (focus != null && !target) throw new Error('강조 위치 확인 필요 ' + JSON.stringify(focus))
      const image = await loadImage(await panel.screenshot({ animations: 'disabled' }))
      return { image, anchors, target, width: bounds.width, height: bounds.height }
    }
    await prepare({ page, show, capture })
  } finally {
    await browser?.close()
    await server.close()
  }
}

// 표는 Vue가 정렬한 다음의 행과 표시 열, 차트는 봉 또는 막대의 위치를 사용한다.
function findTarget(panel, focus) {
  let el
  if (Array.isArray(focus)) {
    const [row, col] = focus
    el =
      panel.querySelector('tbody')?.rows[row]?.cells[col] ??
      panel.querySelectorAll('.card')[row]?.children[col] ??
      panel.querySelectorAll('.candles g')[row] ??
      panel.querySelectorAll('.bars li')[row]
  } else {
    el = [...panel.querySelectorAll('[data-test], [data-action], [data-order-type]')].find((n) =>
      [n.dataset.test, n.dataset.action, n.dataset.orderType].includes(focus),
    )
    if (!el) {
      const keys = [
        'cash',
        'reservedCash',
        'totalPurchaseAmount',
        'totalMarketValue',
        'totalUnrealizedPnl',
        'totalReturnRate',
        'realizedPnl',
        'totalAssets',
      ]
      el = panel.querySelectorAll('.tutor-portfolio dl > div')[keys.indexOf(focus)]
    }
    if (el?.localName === 'dd') el = el.parentElement
  }
  if (!el) return null
  const { x, y, width, height } = el.getBoundingClientRect()
  return { x, y, width, height }
}

async function showOrder({ page, show }, app) {
  const { side, quantity, limitPrice, name, confirm } = app
  await show(
    'order',
    {
      stepId: 'intro',
      allowedActions: ['BUY', 'SELL', 'HOLD'],
      stocks: [{ symbol: 'STAR', name, prices: [limitPrice ?? 0] }],
      tick: 0,
    },
    328,
  )
  await page.locator('[data-action=' + side + ']').click()
  if (limitPrice == null) await page.locator('[data-order-type=MARKET]').click()
  else await page.locator('[data-test=limit-price]').fill(String(limitPrice))
  const field = page.locator('[data-test=quantity]')
  await field.fill(String(quantity))
  await field.blur()
  if (confirm) await page.locator('[data-test=confirm-order]').click()
}

async function showPortfolio({ show, page }, app) {
  const {
    cash = 0,
    reservedCash = 0,
    totalPurchaseAmount = 0,
    totalMarketValue = 0,
    realizedPnl = 0,
  } = app
  const totalUnrealizedPnl = totalMarketValue - totalPurchaseAmount
  const portfolio = {
    cash,
    reservedCash,
    totalPurchaseAmount,
    totalMarketValue,
    realizedPnl,
    totalUnrealizedPnl,
    totalReturnRate: totalPurchaseAmount ? (100 * totalUnrealizedPnl) / totalPurchaseAmount : 0,
    totalAssets: cash + totalMarketValue,
    holdings: [],
    pendingOrders: [],
    tick: 0,
  }
  await show('portfolio', { portfolio, stocks: [] }, 318)
  // 요약 아래의 보유 종목 목록은 이번 캡처에 포함하지 않는다.
  await page.locator('.tutor-portfolio .note').evaluate((el) => (el.hidden = true))
}

export async function captureLesson(lesson) {
  await capturePanels(async (tools) => {
    if (lesson.prepare) await lesson.prepare(tools)
    for (const scene of lesson.scenes) {
      const { app } = scene
      if (!app) continue
      const { kind, focus } = app
      if (kind === 'order') {
        await showOrder(tools, { name: lesson.subject, ...app })
      } else if (kind === 'portfolio') {
        await showPortfolio(tools, app)
      } else {
        const rows = app.rows.map((row, i) => ({ id: String(i), ...row }))
        if (kind === 'CandleChart' || kind === 'AssetGraph') {
          await tools.show(
            kind,
            { rows },
            kind === 'CandleChart' ? Math.min(rows.length * 60, 350) : 400,
          )
        } else {
          await tools.show('material', { kind, rows }, app.width ?? 296)
        }
      }
      scene.fullPanel = kind === 'order' || kind === 'portfolio'
      scene.capture = await tools.capture(focus)
    }
  })
}
