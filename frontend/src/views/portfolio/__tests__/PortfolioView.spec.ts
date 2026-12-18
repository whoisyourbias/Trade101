import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { useAuthStore } from '@/stores/auth'
import PortfolioView from '../PortfolioView.vue'
import { balancePage, connected, deferred, deposit } from './fixtures'

vi.mock('@/api/account')
vi.mock('@/api/memberSse', () => ({ readMemberStream: () => new Promise<void>(() => {}) }))
vi.mock('vue-router', () => ({ useRouter: () => ({ replace: () => Promise.resolve() }) }))

it('계좌 요약의 0과 누락, 음수 수익률, 한국 시간 조회 시각을 표시한다', async () => {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  vi.mocked(account.getBalance).mockResolvedValue(balancePage)
  vi.mocked(account.getDeposit).mockResolvedValue(deposit)
  const view = mount(PortfolioView, { global: { plugins: [pinia] } })
  try {
    await flushPromises()
    const summary = view.get('section[aria-labelledby="portfolio-summary"]')
    expect(summary.text()).toContain('확인 불가')
    expect(summary.text()).toContain('2,000,000원')
    expect(summary.text()).toContain('0원')
    expect(summary.text()).toContain('-2.35%')
    expect(summary.get('time').text()).toBe('2026-12-13 09:00 KST')
  } finally {
    view.unmount()
  }
})

it('잔고와 예수금을 독립적으로 표시하고 예수금의 0원과 누락을 구별한다', async () => {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  const cashResponse = deferred<typeof deposit>()
  vi.mocked(account.getBalance).mockResolvedValue(balancePage)
  vi.mocked(account.getDeposit).mockReturnValue(cashResponse.promise)
  const view = mount(PortfolioView, { global: { plugins: [pinia] } })
  try {
    await flushPromises()
    const cash = view.get('section[aria-labelledby="portfolio-cash"]')
    expect(cash.get('[role="status"]').text()).toContain('조회하는 중')
    expect(cash.find('time').exists()).toBe(false)
    expect(view.get('section[aria-labelledby="portfolio-summary"] time').text())
      .toBe('2026-12-13 09:00 KST')

    cashResponse.resolve({
      ...deposit,
      estimatedDepositD1: 0,
      queriedAt: '2026-12-15T02:30:00Z',
    })
    await flushPromises()

    expect(cash.find('[role="status"]').exists()).toBe(false)
    expect(cash.findAll('dt').map((term) => term.text())).toEqual([
      '예수금', '주문가능금액', 'D+1 추정예수금', 'D+2 추정예수금',
    ])
    expect(cash.findAll('dd').map((detail) => detail.text())).toEqual([
      '1,000,000원', '850,000원', '0원', '확인 불가',
    ])
    expect(cash.get('time').text()).toBe('2026-12-15 11:30 KST')
    expect(cash.get('time').attributes('datetime')).toBe('2026-12-15T02:30:00Z')
    expect(cash.text()).toContain('주문 성공')
  } finally {
    view.unmount()
  }
})

it('모든 금액이 누락된 정상 조회에도 완료 시각을 표시한다', async () => {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  vi.mocked(account.getBalance).mockResolvedValue(balancePage)
  vi.mocked(account.getDeposit).mockResolvedValue({
    ...deposit,
    depositAmount: null,
    availableOrderAmount: null,
  })
  const view = mount(PortfolioView, { global: { plugins: [pinia] } })
  try {
    await flushPromises()
    const cash = view.get('section[aria-labelledby="portfolio-cash"]')
    expect(cash.findAll('dd').map((detail) => detail.text()))
      .toEqual(Array<string>(4).fill('확인 불가'))
    expect(cash.get('time').text()).toBe('2026-12-13 09:01 KST')
    expect(cash.find('[role="alert"]').exists()).toBe(false)
  } finally {
    view.unmount()
  }
})

it('계좌 요약의 총평가손익과 총수익률을 부호에 따라 색으로 구분한다', async () => {
  const tones = async (summary: Partial<typeof balancePage.summary>) => {
    const pinia = createPinia()
    useAuthStore(pinia).session = connected
    vi.mocked(account.getBalance).mockResolvedValue({ ...balancePage, summary: { ...balancePage.summary, ...summary } })
    vi.mocked(account.getDeposit).mockResolvedValue(deposit)
    const view = mount(PortfolioView, { global: { plugins: [pinia] } })
    try {
      await flushPromises()
      const details = view.get('section[aria-labelledby="portfolio-summary"]').findAll('dd')
      return details.map((detail) => detail.classes().filter((name) => name === 'gain' || name === 'loss'))
    } finally {
      view.unmount()
    }
  }
  expect(await tones({})).toEqual([[], [], [], ['loss']])
  expect(await tones({ totalEvaluationProfitLoss: 1200, totalProfitRatePercent: 0.5 }))
    .toEqual([[], [], ['gain'], ['gain']])
  expect(await tones({ totalEvaluationProfitLoss: null, totalProfitRatePercent: -1 }))
    .toEqual([[], [], [], ['loss']])
})

it('보유 종목 제목 옆에 첫 묶음 조회 시각을 표시하고 잔고가 없으면 두지 않는다', async () => {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  const balance = deferred<typeof balancePage>()
  vi.mocked(account.getBalance).mockReturnValue(balance.promise)
  vi.mocked(account.getDeposit).mockResolvedValue(deposit)
  const view = mount(PortfolioView, { global: { plugins: [pinia] } })
  try {
    await flushPromises()
    expect(view.find('[data-testid="holdings-queried-at"]').exists()).toBe(false)
    balance.resolve(balancePage)
    await flushPromises()
    const queriedAt = view.get('[data-testid="holdings-queried-at"]')
    expect(queriedAt.text()).toBe('2026-12-13 09:00 KST 조회')
    expect(queriedAt.get('time').attributes('datetime')).toBe(balancePage.queriedAt)
  } finally {
    view.unmount()
  }
})
