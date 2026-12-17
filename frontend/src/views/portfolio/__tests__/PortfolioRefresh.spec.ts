import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { ApiError } from '@/api/errors'
import { useAuthStore } from '@/stores/auth'
import PortfolioView from '../PortfolioView.vue'
import { balancePage, connected, deferred, deposit } from './fixtures'

vi.mock('@/api/account')
vi.mock('@/api/memberSse', () => ({ readMemberStream: () => new Promise<void>(() => {}) }))
vi.mock('vue-router', () => ({ useRouter: () => ({ replace: () => Promise.resolve() }) }))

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
    expect(view.text()).toContain('이전 조회')
    expect(view.get('time').text()).toBe('2026-12-13 09:00 KST')
    await view.get('[data-testid="retry-balance"]').trigger('click')
    await flushPromises()
    expect(view.get('time').text()).toBe('2026-12-13 09:02 KST')
    expect(view.text()).not.toContain('이전 조회')
    expect(account.getDeposit).toHaveBeenCalledTimes(2)
  } finally {
    view.unmount()
  }
})
