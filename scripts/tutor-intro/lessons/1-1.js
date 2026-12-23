import { g, box, circle, type, layer, wave, ease, pop, path } from '../draw.js'
import { ink, muted, purple, rose, blue, tint, border } from '../theme.js'
import { touch } from '../template.js'
export const price = 4500
export const initialCash = 27000
export const goal = 6
export const buyTime = 26
const sellOrderAt = 47.26
export const sellTime = 55.4
export const endTime = 59.4
export const won = (n) => n.toLocaleString('ko-KR') + '원'

export function account(t) {
  const shares = t < buyTime ? 0 : t < sellTime ? 2 : 1
  return { shares, cash: initialCash - price * shares }
}

export const captions = [
  [0.18, 4.08, '4,500원. 이 돈으로 두 주를 살 수 있을까요?'],
  [4.18, 7.18, '가상 주식 별콩의 현재가를 볼게요.'],
  [7.28, 11.7, '현재가는 가장 최근에 거래된 한 주의 가격이에요.'],
  [11.84, 15.44, '수량은 몇 주를 사고파는지 나타내요.'],
  [15.54, 20.08, '한 주에 4,500원씩 두 주면, 모두 9,000원이죠.'],
  [20.23, 23, '주식을 사는 걸 매수라고 해요.'],
  [23.12, 27.46, '주문한 대로 거래가 이뤄지면 체결됐다고 해요.'],
  [27.62, 30.32, '두 주를 샀더니 현금은 9,000원 줄고,'],
  [30.32, 32.18, '주식은 두 주 늘었어요.'],
  [32.36, 35.1, '주식을 살 때 든 돈은 매입금액,'],
  [35.1, 37.44, '지금 가치는 평가금액이에요.'],
  [37.46, 41.47, '평가금액을 두 주로 나누면 한 주의 가격이에요.'],
  [41.52, 44.47, '목표가 네 주면 두 주를 더 사고,'],
  [44.47, 47.12, '한 주면 한 주를 팔면 돼요.'],
  [47.36, 50.53, '이번엔 같은 가격에 한 주를 팔아 볼게요.'],
  [50.62, 53.57, '주식을 파는 걸 매도라고 해요.'],
  [53.68, 57.38, '매도가 체결되면 현금은 4,500원 늘고,'],
  [57.38, 59.26, '주식은 한 주 남아요.'],
  [59.46, 64.72, '자, 한 주에서 여섯 주로 늘리려면 어떤 주문을 넣을까요?'],
]

const holding = account(buyTime)
const amounts = {
  kind: 'portfolio',
  cash: holding.cash,
  totalPurchaseAmount: initialCash - holding.cash,
  totalMarketValue: holding.shares * price,
}

// 두 주를 가진 같은 시점에서 매입금액과 평가금액, 두 가지 보유 목표를 비교한다.
const comparison = [
  {
    at: 32.26,
    tag: '매입금액',
    lead: '두 주를 살 때',
    focus: '들었던 돈',
    step: 2,
    app: { ...amounts, focus: 'totalPurchaseAmount' },
  },
  {
    at: 35.04,
    tag: '평가금액',
    lead: '지금 가격으로 본',
    focus: '두 주의 가치',
    step: 2,
    app: { ...amounts, focus: 'totalMarketValue' },
  },
  {
    at: 37.41,
    tag: '현재가 구하기',
    lead: '평가금액 ÷ 보유 수량',
    focus: '9,000원 ÷ 2주',
    step: 2,
    panel: '한 주 가격',
    rows: [
      ['평가금액', won(amounts.totalMarketValue)],
      ['보유 수량', holding.shares + '주'],
      ['현재가', won(price)],
    ],
    highlight: 2,
  },
  {
    at: 41.47,
    tag: '수량 늘리기',
    lead: '네 주가 목표라면',
    focus: '부족한 두 주 매수',
    step: 2,
    panel: '목표와 비교',
    tone: 'buy',
    rows: [
      ['목표', '4주'],
      ['지금 보유', '2주'],
      ['더 살 수량', '4 − 2 = 2주'],
    ],
    highlight: 2,
  },
  {
    at: 44.42,
    tag: '수량 줄이기',
    lead: '한 주가 목표라면',
    focus: '남는 한 주 매도',
    step: 2,
    panel: '목표와 비교',
    tone: 'sell',
    rows: [
      ['목표', '1주'],
      ['지금 보유', '2주'],
      ['팔 수량', '2 − 1 = 1주'],
    ],
    highlight: 2,
  },
]
const cuts = [
  [0, '첫 거래 전', '4,500원으로', '두 주를 살 수 있을까?'],
  [4.1, '시세표 읽기', '이 숫자는', '무슨 뜻일까?'],
  [7.25, '현재가', '가장 최근에', '거래된 한 주 가격'],
  [11.75, '주문서 읽기', '사고팔 주식은', '몇 주인가요?'],
  [15.5, '주문 금액', '한 주 가격 × 수량', '4,500원 × 2주'],
  [20.12, '매수', '주식을', '살 때'],
  [23.1, '주문 제출', '거래가', '이뤄지면?'],
  [buyTime, '매수 체결', '현금은 줄고', '주식은 늘고'],
  [sellOrderAt, '다음 주문', '이번에는', '한 주만 팔기'],
  [50.6, '매도', '주식을', '팔 때'],
  [sellTime, '매도 체결', '현금은 늘고', '주식은 줄고'],
  [endTime, '직접 생각해 보기', '여섯 주를 가지려면', '어떤 주문이 필요할까?'],
]

function total(t) {
  layer(0, 489, pop(t, 18.2), 0, () => type('= 9,000원', 0, 0, 65, ink, 900, 'left'))
}

function changes(t, key) {
  const buy = t < sellTime
  const when = buy ? 27.5 : sellTime + 0.1
  const labels = buy ? ['현금  −9,000원', '주식  +2주'] : ['현금  +4,500원', '주식  −1주']
  for (const [i, word] of labels.entries()) {
    layer(i * 216 + 100, 490, pop(t, when + 1.8 * i), 0, () => {
      box(-100, -29, 200, 58, 19, '#ffffff')
      type(word, 0, 0, 25, key, 800)
    })
  }
}

// 1-1의 가상 종목만 주입한다. 실제 매매 서비스와 세션을 공유하지 않는다.
const panelsByState = {}
async function prepare({ show, page, capture }) {
  await show(
    'material',
    { kind: 'QUOTE', rows: [{ id: 'q', price, previousClose: 4000, changeRate: 12.5 }] },
    300,
  )
  panelsByState.quote = await capture()
  for (const [side, quantity, at] of [
    ['BUY', 2, buyTime],
    ['SELL', 1, sellTime],
  ]) {
    const { cash, shares } = account(at)
    await show(
      'material',
      { kind: 'BALANCE', rows: [{ id: 'b', symbol: '별콩', quantity: shares, cash }] },
      300,
    )
    panelsByState[side + 'Balance'] = await capture()
    await show(
      'order',
      {
        stepId: 'intro',
        allowedActions: ['BUY', 'SELL', 'HOLD'],
        stocks: [{ symbol: 'STAR', name: '별콩', prices: [price] }],
        tick: 0,
      },
      328,
    )
    await page.locator('[data-action=' + side + ']').click()
    await page.locator('[data-order-type=MARKET]').click()
    const field = page.locator('[data-test=quantity]')
    await field.fill('1')
    await field.blur()
    panelsByState[side + 'One'] = await capture()
    await field.fill(String(quantity))
    await field.blur()
    panelsByState[side + 'Input'] = await capture()
    await page.locator('[data-test=confirm-order]').click()
    panelsByState[side + 'Confirm'] = await capture()
  }
}
function panel(name, y, width = 388) {
  const { image, height, width: w, anchors } = panelsByState[name]
  const scale = Math.min(width / w, 432 / height)
  const x = (450 - w * scale) / 2
  const top = y - (height * scale) / 2
  g.drawImage(image, x, top, w * scale, height * scale)
  return (target, t, at, from = target, until = Infinity) => {
    if (t >= at - 0.85 && t < until) {
      const first = anchors[from],
        last = anchors[target]
      const progress = ease(t, at - 0.85, 0.4) * (1 - ease(t, until - 0.27, 0.27))
      box(
        x + first.left * scale - 2,
        top + first.top * scale - 2,
        (last.left + last.width - first.left) * scale + 4,
        (last.top + last.height - first.top) * scale + 4,
        8,
        purple + '0a',
        purple,
        2.5 * progress,
      )
    }
    const point = anchors[target]
    touch(x + point.x * scale, top + point.y * scale, t, at)
  }
}

function quote(t) {
  const focus = ease(t, 4.2)
  type('현재가', 36, 135, 25, muted, 650, 'left')
  layer(38, 199, 1 + 0.018 * wave(t, 2) * focus, 0, () =>
    type(won(price), 0, 0, 60, ink, 850, 'left', 224),
  )
  layer(345, 197, pop(t, 7.55), 0, () => {
    box(-72, -27, 144, 54, 10, tint)
    type('한 주 가격', 0, 0, 24, purple, 800)
  })
  panel('quote', 317)('td3', t, 5.8, 'th0')
  type('내 현금', 37, 436, 23, muted, 600, 'left')
  type(won(account(t).cash), 414, 436, 25, purple, 800, 'right')
}

function order(t) {
  const sell = t >= sellOrderAt
  const side = sell ? 'SELL' : 'BUY'
  const confirmTime = sell ? 51.7 : 20.12
  const submitTime = sell ? 53.64 : 23
  if (t >= submitTime) {
    layer(225, 190, pop(t, submitTime), 0, () => {
      circle(0, 0, 51, tint)
      for (const i of [-1, 0, 1]) circle(i * 21, 5 * wave(t + i * 0.15, 0.95), 6, purple)
    })
    type('주문 제출', 225, 297, 36, ink, 850)
    type('체결 대기 중', 225, 353, 25, muted, 650)
    return
  }
  const suffix = t >= confirmTime ? 'Confirm' : t < 13.8 ? 'One' : 'Input'
  const point = panel(side + suffix, 240, 400)
  if (t < confirmTime) {
    if (sell) point('SELL', t, 48.5, 'SELL', 49.15)
    point('quantity', t, sell ? 49.7 : 13.8, 'quantity', sell ? 50.8 : 16.5)
    point('confirm-order', t, confirmTime)
  } else point('submit-order', t, submitTime)
}

function portfolio(t) {
  const isGoal = t >= endTime
  const buy = t < sellOrderAt
  const key = isGoal ? purple : buy ? rose : blue
  const { shares } = account(t)
  const at = isGoal ? endTime : buy ? buyTime : sellTime
  layer(225, 170, pop(t, at, 0.45), 0, () => {
    circle(0, 0, 54, key)
    if (isGoal) type('?', 0, 0, 62, 'white', 900)
    else path('M-22 0 L-6 16 L24 -16', null, 'white', 9)
  })
  type(
    isGoal ? '수량을 비교해 보세요' : buy ? '2주 매수 체결' : '1주 매도 체결',
    225,
    271,
    33,
    ink,
    850,
  )

  if (!isGoal) {
    panel(buy ? 'BUYBalance' : 'SELLBalance', 376)
    return
  }
  box(27, 319, 396, 139, 16, tint)
  type('지금 보유', 47, 357, 24, muted, 600, 'left')
  type(shares + '주', 401, 357, 30, ink, 800, 'right')
  box(49, 388, 352, 2, 0, border)
  type('목표', 47, 422, 24, muted, 600, 'left')
  type(goal + '주', 401, 422, 30, key, 800, 'right')
}

const panels = [
  [0, '가상 시세', quote, 0],
  [11.75, '주문서', order, 1],
  [buyTime, '내 계좌', portfolio, 1],
  [sellOrderAt, '주문서', order, 3],
  [sellTime, '내 계좌', portfolio, 3],
  [endTime, '내 계좌', portfolio, 4],
]
export default {
  prepare,
  title: '1-1   생애 첫 주식 거래',
  notice: '가상 거래   ·   거래 비용 0원',
  subject: '별콩',
  seconds: 65,
  captions,
  steps: ['시세', '매수', '비교', '매도', '목표'],
  sources: [
    '2026-12-23 Trade101 concepts.json 및 tutorial-1-1.json',
    '2026-12-23 https://regulation.krx.co.kr/contents/RGL/03/03010100/RGL03010100T3.jsp',
  ],
  scenes: [
    ...comparison,
    ...cuts.map(([at, tag, lead, focus]) => {
      const [panelAt, panel, draw, step] = panels.findLast(([s]) => at >= s)
      const tone =
        at >= endTime ? undefined : at >= sellOrderAt ? 'sell' : at >= 20.12 ? 'buy' : undefined
      const extra = at === 15.5 ? total : at === buyTime || at === sellTime ? changes : undefined
      return {
        at,
        tag,
        lead,
        focus,
        step,
        tone,
        panelAt,
        panel,
        draw,
        extra,
        fullPanel: draw === order,
      }
    }),
  ].sort((a, b) => a.at - b.at),
}
