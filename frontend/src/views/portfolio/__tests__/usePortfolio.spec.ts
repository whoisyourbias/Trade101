import { flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { effectScope } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { ApiError } from '@/api/errors'
import { useAuthStore } from '@/stores/auth'
import { usePortfolio } from '../usePortfolio'
import { balancePage, connected, deposit } from './fixtures'

vi.mock('@/api/account')
const requests = vi.mocked(account)
let scope: ReturnType<typeof effectScope>

beforeEach(() => {
  vi.resetAllMocks()
  setActivePinia(createPinia())
  useAuthStore().session = connected
  scope = effectScope()
  requests.getBalance.mockResolvedValue(balancePage)
  requests.getDeposit.mockResolvedValue(deposit)
})
afterEach(() => scope.stop())

it('조회 두 건을 독립 실행하고 후속 페이지의 요약을 통째로 반영한다', async () => {
  const first = Promise.withResolvers<typeof balancePage>()
  requests.getBalance.mockReturnValueOnce(first.promise)
  const portfolio = scope.run(usePortfolio)!
  await flushPromises()
  expect(portfolio.deposit.result).toEqual(deposit)
  expect(portfolio.latestBalance.value).toBeUndefined()
  expect(requests.getBalance).toHaveBeenCalledOnce()
  expect(requests.getDeposit).toHaveBeenCalledOnce()

  first.resolve(balancePage)
  await flushPromises()
  const next = { ...balancePage, summary: { ...balancePage.summary, totalEvaluationAmount: null },
    hasMore: false, nextCursor: null, queriedAt: '2026-12-13T00:02:00Z' }
  requests.getBalance.mockResolvedValueOnce(next)
  await portfolio.loadNextPage()
  expect(requests.getBalance).toHaveBeenLastCalledWith('a+b/==', expect.any(AbortSignal))
  expect(portfolio.balance.result).toEqual([balancePage, next])
  expect(portfolio.latestBalance.value).toEqual(next)
})

it('회원 전환 뒤 이전 잔고의 늦은 성공을 폐기한다', async () => {
  const old = Promise.withResolvers<typeof balancePage>()
  requests.getBalance.mockReturnValueOnce(old.promise)
  const portfolio = scope.run(usePortfolio)!
  const fresh = { ...balancePage, queriedAt: '2026-12-13T00:09:00Z' }
  requests.getBalance.mockResolvedValueOnce(fresh)
  useAuthStore().session = { ...connected, memberId: '2' }
  await flushPromises()
  old.resolve(balancePage)
  await flushPromises()
  expect(portfolio.latestBalance.value).toEqual(fresh)
})

it.each([
  ['balance', new ApiError('AUTH_REQUIRED', '로그인이 필요합니다.', 401)],
  ['deposit', new ApiError('KIWOOM_CONNECTION_REQUIRED', '연결이 필요합니다.', 403)],
] as const)('%s 권한 오류 뒤 다른 영역의 늦은 성공을 폐기한다', async (area, error) => {
  const pendingBalance = Promise.withResolvers<typeof balancePage>()
  const pendingDeposit = Promise.withResolvers<typeof deposit>()
  requests.getBalance.mockReturnValueOnce(pendingBalance.promise)
  requests.getDeposit.mockReturnValueOnce(pendingDeposit.promise)
  const portfolio = scope.run(usePortfolio)!
  if (area === 'balance') pendingBalance.reject(error)
  else pendingDeposit.reject(error)
  await flushPromises()
  expect(portfolio.accessError.value).toEqual(error)
  pendingBalance.resolve(balancePage)
  pendingDeposit.resolve(deposit)
  await flushPromises()
  expect(portfolio.latestBalance.value).toBeUndefined()
  expect(portfolio.deposit.result).toBeNull()
})
