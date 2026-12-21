import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import type { Portfolio } from '@/types/tutor'
import TutorPortfolio from '../TutorPortfolio.vue'

/** #171 4-4 시나리오의 가격 하락 시점 값. 화면 계산과 구분하려고 서버 값을 일부러 어긋나게 둔다. */
const portfolio: Portfolio = {
  tick: 1, cash: 450000, reservedCash: 38000,
  holdings: [{
    symbol: 'AAA', quantity: 30, reservedQuantity: 6, purchaseAmount: 300000, averagePrice: 10000,
    marketValue: 240000, unrealizedPnl: -60000, returnRate: -20, weight: 66.6667,
  }],
  pendingOrders: [{ symbol: 'AAA', action: 'SELL', quantity: 6, limitPrice: 9000 }],
  totalPurchaseAmount: 400000, totalMarketValue: 360000, totalUnrealizedPnl: -40000, totalReturnRate: -10,
  realizedPnl: 10000, totalAssets: 810000,
}

it('주문 가능액과 매도 가능 수량만 차이로 표시하고 나머지는 서버 값을 그대로 보여 준다', () => {
  const view = mount(TutorPortfolio, { props: { portfolio, stocks: [{ symbol: 'AAA', name: '가상전자', prices: [10000, 8000] }] } })
  expect(view.get('[data-test="available-cash"]').text()).toBe('412,000원')
  expect(view.get('[data-test="available-quantity"]').text()).toBe('24주')
  expect(view.get('[data-test="holding-AAA"]').text()).toContain('가상전자')
  expect(view.get('[data-test="holding-AAA"]').text()).toContain('-60,000원')
  expect(view.get('[data-test="weight"]').text()).toBe('66.6667%')
  expect(view.get('[data-test="total-unrealized"]').text()).toBe('-40,000원')
  expect(view.get('[data-test="realized"]').text()).toBe('+10,000원')
  expect(view.get('[data-test="weight-note"]').text()).toContain('현금을 제외한 보유 주식')
  expect(view.text()).toContain('대기 · 가상전자 매도 9,000원 6주')
})
