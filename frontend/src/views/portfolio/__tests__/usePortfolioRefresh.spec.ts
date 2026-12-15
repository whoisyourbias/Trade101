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
const error = new ApiError('NETWORK_ERROR', '조회에 실패했습니다.')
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

it('잔고 재시도는 예수금 결과를 유지한다', async () => {
  requests.getBalance.mockRejectedValueOnce(error)
  const portfolio = scope.run(usePortfolio)!
  await flushPromises()
  expect(portfolio.balance.error).toEqual(error)
  await portfolio.retryBalance()
  expect(portfolio.latestBalance.value).toEqual(balancePage)
  expect(portfolio.deposit.result).toEqual(deposit)
  expect(requests.getDeposit).toHaveBeenCalledOnce()
})

it.each(['balance', 'deposit'] as const)('%s만 실패해도 전체 새로고침은 영역당 한 번 진행한다', async (area) => {
  const portfolio = scope.run(usePortfolio)!
  await flushPromises()
  const newBalance = { ...balancePage, queriedAt: '2026-12-13T00:04:00Z' }
  const newDeposit = { ...deposit, queriedAt: '2026-12-13T00:05:00Z' }
  if (area === 'balance') requests.getBalance.mockRejectedValueOnce(error)
  else requests.getBalance.mockResolvedValueOnce(newBalance)
  if (area === 'deposit') requests.getDeposit.mockRejectedValueOnce(error)
  else requests.getDeposit.mockResolvedValueOnce(newDeposit)
  await Promise.all([portfolio.refreshAll(), portfolio.refreshAll()])
  expect(requests.getBalance).toHaveBeenCalledTimes(2)
  expect(requests.getDeposit).toHaveBeenCalledTimes(2)
  expect(portfolio.latestBalance.value).toEqual(area === 'balance' ? balancePage : newBalance)
  expect(portfolio.deposit.result).toEqual(area === 'deposit' ? deposit : newDeposit)
  expect(portfolio[area].stale).toBe(true)
})

it('늦은 다음 페이지를 무시하고 400 커서 오류를 첫 페이지에서 복구한다', async () => {
  const portfolio = scope.run(usePortfolio)!
  await flushPromises()
  const delayed = Promise.withResolvers<typeof balancePage>()
  requests.getBalance.mockReturnValueOnce(delayed.promise)
  const next = portfolio.loadNextPage()
  await portfolio.refreshAll()
  delayed.resolve({ ...balancePage, queriedAt: '2026-12-13T00:08:00Z' })
  await next
  expect(portfolio.balance.result).toEqual([balancePage])

  requests.getBalance.mockRejectedValueOnce(new ApiError('INVALID_INPUT', '잘못된 커서입니다.', 400))
  await portfolio.loadNextPage()
  expect(portfolio.loadNextPage()).toBeUndefined()
  await portfolio.retryBalance()
  expect(requests.getBalance).toHaveBeenLastCalledWith(undefined, expect.any(AbortSignal))
})
