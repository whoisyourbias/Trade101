import { flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { effectScope } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { getSession } from '@/api/auth'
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
