import { flushPromises, mount } from '@vue/test-utils'
import { RouterView } from 'vue-router'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { getSession, login } from '@/api/auth'
import { getStepPortfolio, getTutorial, submitCheckpoint } from '@/api/tutor'
import { ApiError } from '@/api/errors'
import type { Portfolio } from '@/types/tutor'
import router from '../index'

vi.mock('@/api/auth', () => ({
  getSession: vi.fn<typeof getSession>(),
  login: vi.fn<typeof login>(),
}))
vi.mock('@/api/tutor', () => ({
  getTutorial: vi.fn<typeof getTutorial>(),
  getStepPortfolio: vi.fn<typeof getStepPortfolio>(),
  submitCheckpoint: vi.fn<typeof submitCheckpoint>(),
}))

const guest = { authenticated: false, memberId: null, kiwoomConnectionStatus: null }
const disconnectedMember = { authenticated: true as const, memberId: '1', kiwoomConnectionStatus: 'DISCONNECTED' as const }

beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
})

describe('AI 튜터 경로', () => {
  it.each([
    ['/tutor', 'tutor-home'],
    ['/tutor/tutorials/tutorial-01', 'tutor-tutorial'],
    ['/tutor/report', 'tutor-report'],
  ])('%s는 비회원을 로그인으로 보내고 키움 미연결 회원은 연다', async (path, name) => {
    vi.mocked(getSession).mockResolvedValueOnce(guest)
    await router.push(path)
    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.next).toBe(name)

    vi.mocked(getSession).mockResolvedValue(disconnectedMember)
    await router.push(path)
    expect(router.currentRoute.value.name).toBe(name)
  })

  it('기존 이용 안내 화면은 그대로 열린다', async () => {
    await router.push('/tutorial')
    expect(router.currentRoute.value.name).toBe('tutorial')
    expect(getSession).not.toHaveBeenCalled()
  })

  it('로그인 뒤 보던 튜토리얼로 돌아간다', async () => {
    vi.mocked(getSession).mockResolvedValueOnce(guest)
    await router.push('/tutor/tutorials/tutorial-02')
    expect(router.currentRoute.value.query.tutorialId).toBe('tutorial-02')

    vi.mocked(getSession).mockResolvedValue(disconnectedMember)
    vi.mocked(login).mockResolvedValue({ ...disconnectedMember, showKiwoomOnboarding: false })
    const pinia = createPinia()
    setActivePinia(pinia)
    const view = mount(RouterView, { global: { plugins: [pinia, router] } })
    try {
      await flushPromises()
      await view.get('#login-email').setValue('member@example.test')
      await view.get('#login-password').setValue('local demo password')
      await view.get('form').trigger('submit')
      await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('tutor-tutorial'))
      expect(router.currentRoute.value.params.tutorialId).toBe('tutorial-02')
    } finally {
      view.unmount()
    }
  })

  it('진행 중 세션이 만료되면 로그인 화면에서 처음부터 다시 시작한다고 알린다', async () => {
    const portfolio: Portfolio = {
      tick: 0, cash: 1000, reservedCash: 0, holdings: [], pendingOrders: [], totalPurchaseAmount: 0, totalMarketValue: 0,
      totalUnrealizedPnl: 0, totalReturnRate: 0, realizedPnl: 0, totalAssets: 1000,
    }
    vi.mocked(getSession).mockResolvedValue(disconnectedMember)
    vi.mocked(getTutorial).mockResolvedValue({
      id: 't1', title: '수업', area: 'BASIC', scenario: { initialCash: 1000, stocks: [] },
      steps: [{ id: 'a', type: 'ACTION', tick: 0, concept: 'c', instruction: '관망하세요.', allowedActions: ['HOLD'], guided: true }],
    })
    vi.mocked(getStepPortfolio).mockResolvedValue({ stepId: 'a', portfolio })
    vi.mocked(submitCheckpoint).mockRejectedValue(new ApiError('AUTH_REQUIRED', '로그인 필요', 401))
    const pinia = createPinia()
    setActivePinia(pinia)
    await router.push('/tutor/tutorials/t1')
    const view = mount(RouterView, { global: { plugins: [pinia, router] } })
    try {
      await flushPromises()
      await view.get('[data-action="HOLD"]').trigger('click')
      await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('login'))
      expect(router.currentRoute.value.query).toEqual({ next: 'tutor-tutorial', tutorialId: 't1', expired: '1' })
      await vi.waitFor(() => expect(view.get('[role="status"]').text()).toContain('처음부터 다시 시작'))
    } finally {
      view.unmount()
    }
  })
})
