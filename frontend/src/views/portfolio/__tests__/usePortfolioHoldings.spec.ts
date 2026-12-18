import { flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { effectScope } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { getSession } from '@/api/auth'
import { ApiError } from '@/api/errors'
import { readMemberStream } from '@/api/memberSse'
import { useAuthStore } from '@/stores/auth'
import { usePortfolio } from '../usePortfolio'
import { balancePage, connected, deferred, deposit, holding, holdingsPage } from './fixtures'

vi.mock('@/api/account')
vi.mock('@/api/auth')
vi.mock('@/api/memberSse')
const requests = vi.mocked(account)
let scope: ReturnType<typeof effectScope>

beforeEach(() => {
  vi.resetAllMocks()
  setActivePinia(createPinia())
  useAuthStore().session = connected
  scope = effectScope()
  vi.mocked(getSession).mockResolvedValue(connected)
  vi.mocked(readMemberStream).mockImplementation(() => new Promise<void>(() => {}))
  requests.getBalance.mockResolvedValue(balancePage)
  requests.getDeposit.mockResolvedValue(deposit)
})
afterEach(() => scope.stop())

async function loaded() {
  const portfolio = scope.run(usePortfolio)!
  await flushPromises()
  return portfolio
}

it('더 보기를 연속으로 눌러도 다음 묶음을 한 번만 요청하고 한 번만 붙인다', async () => {
  const portfolio = await loaded()
  const next = deferred<typeof balancePage>()
  requests.getBalance.mockReturnValueOnce(next.promise)
  const first = portfolio.loadNextPage()
  const second = portfolio.loadNextPage()
  next.resolve(holdingsPage([holding]))
  await Promise.all([first, second])
  expect(requests.getBalance).toHaveBeenCalledTimes(2)
  expect(requests.getBalance).toHaveBeenLastCalledWith('a+b/==', expect.any(AbortSignal))
  expect(portfolio.balance.result).toEqual([balancePage, holdingsPage([holding])])
})

const failure = new ApiError('KIWOOM_UPSTREAM_ERROR', '키움 응답 오류', 502)

it('다음 묶음 실패 뒤 기존 목록을 유지하고 같은 지점부터 다시 조회한다', async () => {
  const portfolio = await loaded()
  requests.getBalance.mockRejectedValueOnce(failure)
  await portfolio.loadNextPage()
  expect(portfolio.balance.nextPageFailed).toBe(true)
  expect(portfolio.balance.error).toEqual(failure)
  expect(portfolio.balance.result).toEqual([balancePage])
  expect(portfolio.balance.stale).toBe(false)

  requests.getBalance.mockResolvedValueOnce(holdingsPage([holding]))
  await portfolio.loadNextPage()
  expect(requests.getBalance).toHaveBeenLastCalledWith('a+b/==', expect.any(AbortSignal))
  expect(portfolio.balance.nextPageFailed).toBe(false)
  expect(portfolio.balance.result).toEqual([balancePage, holdingsPage([holding])])
})

it('이어보기 지점이 거절되면 자동으로 처음부터 조회하지 않고 선택 시에만 목록을 교체한다', async () => {
  const portfolio = await loaded()
  requests.getBalance.mockRejectedValueOnce(new ApiError('INVALID_INPUT', '잘못된 요청입니다.', 400))
  await portfolio.loadNextPage()
  await flushPromises()
  expect(portfolio.balance.nextPageFailed).toBe(true)
  expect(portfolio.balance.stale).toBe(true)
  expect(portfolio.loadNextPage()).toBeUndefined()
  expect(requests.getBalance).toHaveBeenCalledTimes(2)

  const fresh = holdingsPage([holding], { queriedAt: '2026-12-13T00:07:00Z' })
  requests.getBalance.mockResolvedValueOnce(fresh)
  await portfolio.retryBalance()
  expect(requests.getBalance).toHaveBeenLastCalledWith(undefined, expect.any(AbortSignal))
  expect(portfolio.balance.result).toEqual([fresh])
  expect(portfolio.balance.nextPageFailed).toBe(false)
  expect(portfolio.balance.stale).toBe(false)
})

it('처음부터 다시 조회한 뒤 늦게 도착한 이전 다음 묶음을 버린다', async () => {
  const portfolio = await loaded()
  requests.getBalance.mockRejectedValueOnce(failure)
  await portfolio.loadNextPage()
  const late = deferred<typeof balancePage>()
  requests.getBalance.mockReturnValueOnce(late.promise)
  const retrying = portfolio.loadNextPage()
  const fresh = holdingsPage([holding], { queriedAt: '2026-12-13T00:08:00Z' })
  requests.getBalance.mockResolvedValueOnce(fresh)
  await portfolio.refreshAll()
  late.resolve(holdingsPage([holding], { queriedAt: '2026-12-13T00:01:00Z' }))
  await retrying
  expect(portfolio.balance.result).toEqual([fresh])
})

it('첫 묶음 실패는 다음 묶음 실패로 표시하지 않는다', async () => {
  requests.getBalance.mockRejectedValueOnce(failure)
  const portfolio = await loaded()
  expect(portfolio.balance.error).toEqual(failure)
  expect(portfolio.balance.nextPageFailed).toBe(false)
})

it('회원이 바뀌면 다음 묶음 실패 표시를 지운다', async () => {
  const portfolio = await loaded()
  requests.getBalance.mockRejectedValueOnce(failure)
  await portfolio.loadNextPage()
  useAuthStore().session = { ...connected, memberId: '2' }
  await flushPromises()
  expect(portfolio.balance.nextPageFailed).toBe(false)
  expect(portfolio.balance.result).toEqual([balancePage])
})

it.each([
  new ApiError('AUTH_REQUIRED', '로그인이 필요합니다.', 401),
  new ApiError('KIWOOM_CONNECTION_REQUIRED', '연결이 필요합니다.', 403),
])('다음 묶음 접근 오류 $code는 목록을 지우고 접근 복구로 넘긴다', async (error) => {
  const portfolio = await loaded()
  vi.mocked(getSession).mockReturnValue(new Promise(() => {}))
  requests.getBalance.mockRejectedValueOnce(error)
  await portfolio.loadNextPage()
  expect(portfolio.balance.result).toBeNull()
  expect(portfolio.balance.nextPageFailed).toBe(false)
  expect(portfolio.accessRecovery.value).toBe(true)
})

it('다음 묶음 실패 뒤 처음부터 다시 조회 중 세션을 다시 확인해도 다음 묶음 실패로 남긴다', async () => {
  const portfolio = await loaded()
  requests.getBalance.mockRejectedValueOnce(failure)
  await portfolio.loadNextPage()
  requests.getBalance.mockReturnValueOnce(new Promise(() => {}))
  void portfolio.retryBalance()
  await portfolio.recheckSession()
  await flushPromises()
  expect(portfolio.sessionCheck.value).toBe('ready')
  expect(portfolio.balance.error).toEqual(failure)
  expect(portfolio.balance.nextPageFailed).toBe(true)
  expect(portfolio.balance.result).toEqual([balancePage])
})

it('첫 묶음 재시도 중 세션을 다시 확인하면 첫 묶음 실패로 남긴다', async () => {
  requests.getBalance.mockRejectedValueOnce(failure)
  const portfolio = await loaded()
  requests.getBalance.mockReturnValueOnce(new Promise(() => {}))
  void portfolio.retryBalance()
  await portfolio.recheckSession()
  await flushPromises()
  expect(portfolio.balance.error).toEqual(failure)
  expect(portfolio.balance.nextPageFailed).toBe(false)
})
