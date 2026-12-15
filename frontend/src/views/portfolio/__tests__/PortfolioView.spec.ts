import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { useAuthStore } from '@/stores/auth'
import PortfolioView from '../PortfolioView.vue'
import { balancePage, connected, deposit } from './fixtures'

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
    expect(view.text()).toContain('확인 불가')
    expect(view.text()).toContain('2,000,000원')
    expect(view.text()).toContain('0원')
    expect(view.text()).toContain('-2.35%')
    expect(view.get('time').text()).toBe('2026-12-13 09:00 KST')
  } finally {
    view.unmount()
  }
})
