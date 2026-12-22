import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { Material, MaterialKind, MaterialRow, Portfolio } from '@/types/tutor'
import TutorMaterial from '../materials/TutorMaterial.vue'

/** 공유 명세 "자료 형식"의 입력 행 예시 */
const exampleRows: Record<MaterialKind, MaterialRow[]> = {
  QUOTE: [{ id: 'r1', price: 10500, previousClose: 10000, changeRate: 5 }],
  ORDER_BOOK: [
    { id: 'r1', side: 'BUY', price: 10500, quantity: 100, priority: 1 },
    { id: 'r2', side: 'SELL', price: 10600, quantity: 50, priority: 1 },
  ],
  ORDER_HISTORY: [{ id: 'r1', time: '10:01', ordered: 10, filled: 4, remaining: 6 }],
  ORDER_CONFIRM: [{ id: 'r1', side: 'SELL', orderType: 'LIMIT', quantity: 10, limitPrice: 10100 }],
  BALANCE: [{ id: 'r1', symbol: 'AAA', quantity: 10, reservedQuantity: 6, availableQuantity: 4, cash: 40000, reservedCash: 38000, availableCash: 2000 }],
  STATEMENT: [{ id: 'r1', grossProfit: 1000, fee: 300, tax: 2002, netProfit: -1302 }],
  CALENDAR: [{ id: 'r1', date: '2026-12-21', isBusinessDay: true }, { id: 'r2', date: '2026-12-19', isBusinessDay: false }],
  WITHDRAWAL: [{ id: 'r1', date: '2026-12-21', availableCash: 100000, withdrawableCash: 0 }],
  ASSET_GRAPH: [{ id: 'r1', time: '10:00', label: '보유 주식 중 가상전자', amount: 240000, baseAmount: 300000, weight: 80 }],
  CANDLE: [
    { id: 'today', date: '2026-12-21', period: 'DAY', open: 10500, high: 10800, low: 10100, close: 10300, volume: 200 },
    { id: 'previous', date: '2026-12-18', period: 'DAY', open: 9900, high: 10200, low: 9800, close: 10000, volume: 150 },
  ],
}

const expectedText: Record<MaterialKind, string[]> = {
  QUOTE: ['시세표', '10,500원', '5%'],
  ORDER_BOOK: ['호가창', '매수', '100주'],
  ORDER_HISTORY: ['주문 내역', '10:01', '6주'],
  ORDER_CONFIRM: ['주문 확인', '지정가', '10,100원'],
  BALANCE: ['잔고', '주문 가능액', '2,000원'],
  STATEMENT: ['정산 명세', '-1,302원', '2,002원'],
  CALENDAR: ['영업일 달력', '휴일', '영업일'],
  WITHDRAWAL: ['출금', '출금 가능 금액', '0원'],
  ASSET_GRAPH: ['자산 그래프', '보유 주식 중 가상전자', '80%'],
  CANDLE: ['캔들 차트', '일봉', '10,300원'],
}

const example = (kind: MaterialKind): Material => ({ kind, source: 'EXAMPLE', data: { rows: exampleRows[kind] } })

describe('자료 10종', () => {
  it.each(Object.keys(exampleRows) as MaterialKind[])('%s를 예시 자료로 표시한다', (kind) => {
    const view = mount(TutorMaterial, { props: { material: example(kind), portfolio: null, stocks: [] } })
    expect(view.get('[data-test="material-source"]').text()).toBe('예시 자료')
    for (const text of expectedText[kind]) expect(view.text()).toContain(text)
  })

  it('호가는 가격 내림차순, 캔들은 날짜 오름차순으로 보여 준다', () => {
    const book = mount(TutorMaterial, { props: { material: example('ORDER_BOOK'), portfolio: null, stocks: [] } })
    expect(book.findAll('tbody tr').map((row) => row.text())[0]).toContain('10,600원')
    const candle = mount(TutorMaterial, { props: { material: example('CANDLE'), portfolio: null, stocks: [] } })
    expect(candle.findAll('tbody tr')[0]?.text()).toContain('2026-12-18')
  })
})

describe('화면 항목 선택', () => {
  const targets = [
    { id: 'sell-price', rowId: 'r1', field: 'limitPrice', label: '매도 지정가' },
    { id: 'sell-quantity', rowId: 'r1', field: 'quantity', label: '주문 수량' },
  ]

  it('대상 칸을 누르면 그 대상 ID를 고르고 선택 상태를 표시한다', async () => {
    const view = mount(TutorMaterial, { props: { material: example('ORDER_CONFIRM'), portfolio: null, stocks: [], targets, selected: 'sell-quantity' } })
    await view.get('[data-target="sell-price"]').trigger('click')
    expect(view.emitted('select')).toEqual([['sell-price']])
    expect(view.get('[data-target="sell-quantity"]').attributes('aria-pressed')).toBe('true')
    expect(view.findAll('[data-target]')).toHaveLength(2)
  })

  it('제출 중에는 고를 수 없다', async () => {
    const view = mount(TutorMaterial, { props: { material: example('ORDER_CONFIRM'), portfolio: null, stocks: [], targets, disabled: true } })
    await view.get('[data-target="sell-price"]').trigger('click')
    expect(view.emitted('select')).toBeUndefined()
  })
})

describe('내 가상 계좌 자료', () => {
  const stocks = [{ symbol: 'AAA', name: '가상전자', prices: [10000] }, { symbol: 'BBB', name: '가상화학', prices: [5000] }]
  const portfolio: Portfolio = {
    tick: 0, cash: 40000, reservedCash: 38000, pendingOrders: [],
    holdings: [{ symbol: 'AAA', quantity: 10, reservedQuantity: 6, purchaseAmount: 0, averagePrice: 0, marketValue: 0, unrealizedPnl: 0, returnRate: 0, weight: 100 }],
    totalPurchaseAmount: 0, totalMarketValue: 0, totalUnrealizedPnl: 0, totalReturnRate: 0, realizedPnl: 0, totalAssets: 0,
  }

  it('진입 잔고에서 종목 행을 만들고 예시 자료와 다른 배지를 붙인다', () => {
    const material: Material = { kind: 'BALANCE', source: 'PORTFOLIO', data: { symbol: 'AAA' } }
    const targets = [{ id: 'available', rowId: 'AAA', field: 'availableQuantity', label: '매도 가능 수량' }]
    const view = mount(TutorMaterial, { props: { material, portfolio, stocks, targets } })
    expect(view.get('[data-test="material-source"]').text()).toBe('내 가상 계좌')
    expect(view.get('[data-target="available"]').text()).toBe('4주')
    expect(view.text()).toContain('2,000원')
  })

  it('종목 코드 대신 종목명을 보여 준다', () => {
    const material: Material = { kind: 'BALANCE', source: 'PORTFOLIO', data: { symbol: 'AAA' } }
    const view = mount(TutorMaterial, { props: { material, portfolio, stocks } })
    expect(view.get('tbody tr').text()).toContain('가상전자')
    expect(view.text()).not.toContain('AAA')
  })

  it('보유하지 않은 종목은 수량 0으로 보여 준다', () => {
    const material: Material = { kind: 'BALANCE', source: 'PORTFOLIO', data: { symbol: 'BBB' } }
    const view = mount(TutorMaterial, { props: { material, portfolio, stocks } })
    expect(view.get('tbody tr').text()).toContain('0주')
  })
})
