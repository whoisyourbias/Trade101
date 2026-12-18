import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { ApiError } from '@/api/errors'
import { useAuthStore } from '@/stores/auth'
import PortfolioView from '../PortfolioView.vue'
import { balancePage, connected, deferred, deposit, holding, holdingsPage } from './fixtures'

vi.mock('@/api/account')
vi.mock('@/api/memberSse', () => ({ readMemberStream: () => new Promise<void>(() => {}) }))
vi.mock('vue-router', async () => {
  const { h } = await import('vue')
  return {
    useRouter: () => ({ replace: () => Promise.resolve() }),
    RouterLink: (_props: unknown, { slots }: { slots: import('vue').Slots }) => h('a', slots.default?.()),
  }
})

beforeEach(() => vi.resetAllMocks())

it('전체 새로고침 실패 표시와 잔고 단독 재시도를 제공한다', async () => {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  const nextBalance = deferred<typeof balancePage>()
  vi.mocked(account.getBalance).mockResolvedValueOnce(balancePage)
    .mockReturnValueOnce(nextBalance.promise).mockResolvedValue({ ...balancePage, queriedAt: '2026-12-13T00:02:00Z' })
  vi.mocked(account.getDeposit).mockResolvedValue(deposit)
  const view = mount(PortfolioView, { global: { plugins: [pinia] } })
  try {
    await flushPromises()
    await view.get('[data-testid="refresh-all"]').trigger('click')
    expect(view.get('[data-testid="refresh-all"]').attributes()).toHaveProperty('disabled')
    nextBalance.reject(new ApiError('NETWORK_ERROR', '잔고 조회 실패'))
    await flushPromises()
    const summary = view.get('section[aria-labelledby="portfolio-summary"]')
    expect(summary.text()).toContain('이전 조회')
    expect(view.get('section[aria-labelledby="portfolio-cash"] time').text())
      .toBe('2026-12-13 09:01 KST')
    expect(summary.get('time').text()).toBe('2026-12-13 09:00 KST')
    expect(view.get('[data-testid="holdings-queried-at"]').text()).toBe('이전 조회 · 2026-12-13 09:00 KST 조회')
    await view.get('[data-testid="retry-balance"]').trigger('click')
    await flushPromises()
    expect(summary.get('time').text()).toBe('2026-12-13 09:02 KST')
    expect(view.get('[data-testid="holdings-queried-at"]').text()).toBe('2026-12-13 09:02 KST 조회')
    expect(summary.text()).not.toContain('이전 조회')
    expect(account.getDeposit).toHaveBeenCalledTimes(2)
  } finally {
    view.unmount()
  }
})

it('첫 예수금 조회 실패 후 예수금만 재시도하고 전체 새로고침의 중복 조회를 막는다', async () => {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  const retry = deferred<typeof deposit>()
  vi.mocked(account.getBalance).mockResolvedValue(balancePage)
  vi.mocked(account.getDeposit)
    .mockRejectedValueOnce(new ApiError('NETWORK_ERROR', '예수금 조회 실패'))
    .mockReturnValueOnce(retry.promise)
  const view = mount(PortfolioView, { global: { plugins: [pinia] } })
  try {
    await flushPromises()
    const cash = view.get('section[aria-labelledby="portfolio-cash"]')
    const refresh = view.get<HTMLButtonElement>('[data-testid="refresh-all"]')
    expect(cash.get('[role="alert"]').text()).toBe('예수금 조회 실패')
    expect(cash.find('time').exists()).toBe(false)
    expect(view.get('section[aria-labelledby="portfolio-summary"]').text()).toContain('2,000,000원')

    await cash.get('[data-testid="retry-deposit"]').trigger('click')
    expect(cash.get('[role="status"]').text()).toContain('조회하는 중')
    expect(refresh.element.disabled).toBe(true)
    await refresh.trigger('click')
    expect(account.getBalance).toHaveBeenCalledOnce()
    expect(account.getDeposit).toHaveBeenCalledTimes(2)

    retry.resolve(deposit)
    await flushPromises()
    expect(cash.find('[role="alert"]').exists()).toBe(false)
    expect(cash.get('time').text()).toBe('2026-12-13 09:01 KST')
    expect(cash.text()).toContain('1,000,000원')
    expect(refresh.element.disabled).toBe(false)
  } finally {
    view.unmount()
  }
})

it('전체 새로고침에서 예수금만 실패하면 이전 성공 값과 시각을 유지하고 다시 조회한다', async () => {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  vi.mocked(account.getBalance).mockResolvedValueOnce(balancePage).mockResolvedValue({
    ...balancePage,
    summary: { ...balancePage.summary, totalEvaluationAmount: 3000000 },
  })
  const retry = deferred<typeof deposit>()
  vi.mocked(account.getDeposit)
    .mockResolvedValueOnce(deposit)
    .mockRejectedValueOnce(new ApiError('NETWORK_ERROR', '예수금 갱신 실패'))
    .mockReturnValueOnce(retry.promise)
    .mockResolvedValueOnce({
      ...deposit,
      depositAmount: null,
      availableOrderAmount: 900000,
      queriedAt: '2026-12-15T02:30:00Z',
    })
  const view = mount(PortfolioView, { global: { plugins: [pinia] } })
  try {
    await flushPromises()
    const cash = view.get('section[aria-labelledby="portfolio-cash"]')
    const refresh = view.get<HTMLButtonElement>('[data-testid="refresh-all"]')
    await refresh.trigger('click')
    await flushPromises()
    expect(view.get('section[aria-labelledby="portfolio-summary"]').text()).toContain('3,000,000원')
    expect(cash.get('[role="alert"]').text()).toBe('예수금 갱신 실패')
    expect(cash.text()).toContain('이전 조회')
    expect(cash.text()).toContain('1,000,000원')
    expect(cash.get('time').attributes('datetime')).toBe(deposit.queriedAt)

    await cash.get('[data-testid="retry-deposit"]').trigger('click')
    expect(cash.get('time').attributes('datetime')).toBe(deposit.queriedAt)
    expect(refresh.element.disabled).toBe(true)
    retry.reject(new ApiError('NETWORK_ERROR', '예수금 재시도 실패'))
    await flushPromises()
    expect(refresh.element.disabled).toBe(false)
    expect(cash.get('[role="alert"]').text()).toBe('예수금 재시도 실패')
    expect(cash.get('time').attributes('datetime')).toBe(deposit.queriedAt)

    await cash.get('[data-testid="retry-deposit"]').trigger('click')
    await flushPromises()
    expect(cash.find('[role="alert"]').exists()).toBe(false)
    expect(cash.text()).not.toContain('이전 조회')
    expect(cash.findAll('dd').map((detail) => detail.text()).slice(0, 2))
      .toEqual(['확인 불가', '900,000원'])
    expect(cash.get('time').text()).toBe('2026-12-15 11:30 KST')
    expect(account.getBalance).toHaveBeenCalledTimes(2)
    expect(account.getDeposit).toHaveBeenCalledTimes(4)
  } finally {
    view.unmount()
  }
})

it('다음 묶음 실패는 보유 종목에서만 복구하고 요약의 잔고 재시도는 첫 묶음 실패에만 보인다', async () => {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  vi.mocked(account.getBalance).mockReset()
    .mockResolvedValueOnce({ ...balancePage, holdings: [holding] })
    .mockRejectedValueOnce(new ApiError('KIWOOM_UPSTREAM_ERROR', '키움 응답 오류', 502))
    .mockResolvedValueOnce(holdingsPage([holding], { queriedAt: '2026-12-13T00:03:00Z' }))
  vi.mocked(account.getDeposit).mockResolvedValue(deposit)
  const view = mount(PortfolioView, { global: { plugins: [pinia] } })
  try {
    await flushPromises()
    await view.get('[data-testid="load-more"]').trigger('click')
    await flushPromises()
    expect(view.find('[data-testid="retry-balance"]').exists()).toBe(false)
    expect(view.text()).toContain('키움 응답 오류')
    await view.get('[data-testid="restart-holdings"]').trigger('click')
    await flushPromises()
    expect(account.getBalance).toHaveBeenLastCalledWith(undefined, expect.any(AbortSignal))
    expect(view.findAll('[data-testid="holding-row"]')).toHaveLength(1)
    expect(view.text()).not.toContain('키움 응답 오류')
  } finally {
    view.unmount()
  }
})
