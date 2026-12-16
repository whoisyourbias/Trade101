import { flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { effectScope } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { getSession } from '@/api/auth'
import { readMemberStream } from '@/api/memberSse'
import type { Session } from '@/types/auth'
import { useMemberSseStore } from '@/stores/memberSse'
import { ApiError } from '@/api/errors'
import { useAuthStore } from '@/stores/auth'
import { usePortfolio } from '../usePortfolio'
import { balancePage, connected, deferred, deposit } from './fixtures'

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

it('조회 두 건을 독립 실행하고 후속 페이지의 요약을 통째로 반영한다', async () => {
  const first = deferred<typeof balancePage>()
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
  const old = deferred<typeof balancePage>()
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
  const pendingBalance = deferred<typeof balancePage>()
  const pendingDeposit = deferred<typeof deposit>()
  const portfolio = scope.run(usePortfolio)!
  await flushPromises()
  const session = deferred<Session>()
  vi.mocked(getSession).mockReturnValueOnce(session.promise)
  requests.getBalance.mockReturnValueOnce(pendingBalance.promise)
  requests.getDeposit.mockReturnValueOnce(pendingDeposit.promise)
  const refreshing = portfolio.refreshAll()
  if (area === 'balance') pendingBalance.reject(error)
  else pendingDeposit.reject(error)
  await flushPromises()
  expect(portfolio.sessionCheck.value).toBe('checking')
  expect(portfolio.latestBalance.value).toBeUndefined()
  expect(portfolio.deposit.result).toBeNull()
  pendingBalance.resolve(balancePage)
  pendingDeposit.resolve(deposit)
  await refreshing
  session.resolve(connected)
  await flushPromises()
  expect(portfolio.latestBalance.value).toBeUndefined()
  expect(portfolio.deposit.result).toBeNull()
})


async function beginAccessRecovery() {
  const portfolio = scope.run(() => {
    const state = usePortfolio()
    state.connectRealtime()
    return state
  })!
  await flushPromises()
  const session = deferred<Session>()
  vi.mocked(getSession).mockReturnValueOnce(session.promise)
  requests.getBalance.mockRejectedValueOnce(new ApiError('AUTH_REQUIRED', '로그인이 필요합니다.', 401))
  await portfolio.refreshAll()
  return { portfolio, session }
}

it('추가 알림 중단 전 세션의 성공으로 계좌 접근 확인을 완료하지 않는다', async () => {
  const { portfolio, session } = await beginAccessRecovery()
  const latest = deferred<Session>()
  vi.mocked(getSession).mockReturnValueOnce(latest.promise)
  useMemberSseStore().reconnect()
  session.resolve(connected)
  await flushPromises()
  expect(portfolio.sessionCheck.value).toBe('checking')
  expect(portfolio.latestBalance.value).toBeUndefined()
  expect(portfolio.deposit.result).toBeNull()

  latest.resolve(connected)
  await flushPromises()
  expect(portfolio.sessionCheck.value).toBe('ready')
  expect(portfolio.latestBalance.value).toBeUndefined()
  expect(requests.getBalance).toHaveBeenCalledTimes(2)
  expect(requests.getDeposit).toHaveBeenCalledTimes(2)
})

it('접근 확인에서 다른 회원이면 새 회원의 첫 조회만 실행한다', async () => {
  const { portfolio, session } = await beginAccessRecovery()
  const fresh = { ...balancePage, queriedAt: '2026-12-13T00:09:00Z' }
  requests.getBalance.mockResolvedValueOnce(fresh)
  session.resolve({ ...connected, memberId: '2' })
  await flushPromises()
  expect(portfolio.latestBalance.value).toEqual(fresh)
  expect(requests.getBalance).toHaveBeenCalledTimes(3)
  expect(requests.getDeposit).toHaveBeenCalledTimes(3)
})

it('포트폴리오를 떠나면 지연된 계좌 접근 확인을 적용하지 않는다', async () => {
  const { session } = await beginAccessRecovery()
  scope.stop()
  session.resolve({ ...connected, memberId: '2' })
  await flushPromises()
  expect(useAuthStore().session).toEqual(connected)
  expect(requests.getBalance).toHaveBeenCalledTimes(2)
  expect(requests.getDeposit).toHaveBeenCalledTimes(2)
})
