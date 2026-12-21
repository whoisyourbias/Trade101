import { flushPromises, mount } from '@vue/test-utils'
import { RouterView } from 'vue-router'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { getSession, login } from '@/api/auth'
import router from '../index'

vi.mock('@/api/auth', () => ({
  getSession: vi.fn<typeof getSession>(),
  login: vi.fn<typeof login>(),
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
})
