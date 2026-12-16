import { flushPromises, mount } from '@vue/test-utils'
import { RouterView } from 'vue-router'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { getSession, login } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import type { Session } from '@/types/auth'
import router from '../index'

vi.mock('@/api/auth', () => ({
  getSession: vi.fn<typeof getSession>(),
  login: vi.fn<typeof login>(),
}))

beforeEach(() => {
  setActivePinia(createPinia())
  vi.resetAllMocks()
})

describe('공개·개인 경로', () => {
  it.each([['/', 'home'], ['/tutorial', 'tutorial']])('%s는 세션 조회 없이 열린다', async (path, name) => {
    await router.push(path)
    expect(router.currentRoute.value.name).toBe(name)
    expect(getSession).not.toHaveBeenCalled()
  })

  it.each([['/trade', 'trade'], ['/portfolio', 'portfolio']])('%s 진입에서 로그인과 계좌 연결 상태를 확인한다', async (path, name) => {
    vi.mocked(getSession).mockResolvedValueOnce({ authenticated: false, memberId: null, kiwoomConnectionStatus: null })
    await router.push(path)
    expect(router.currentRoute.value.name).toBe('login')

    vi.mocked(getSession).mockResolvedValue({ authenticated: true, memberId: '1', kiwoomConnectionStatus: 'DISCONNECTED' })
    await router.push(path)
    expect(router.currentRoute.value.name).toBe('kiwoom-connection')

    vi.mocked(getSession).mockResolvedValue({ authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED' })
    await router.push(path)
    expect(router.currentRoute.value.name).toBe(name)
  })

  it('종목의 직접 주소와 재진입에서 선행 0을 유지하고 필요한 계정 상태를 안내한다', async () => {
    vi.mocked(getSession).mockResolvedValueOnce({ authenticated: false, memberId: null, kiwoomConnectionStatus: null })
    await router.push('/stocks/005930')
    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.stockCode).toBe('005930')

    vi.mocked(getSession).mockResolvedValue({ authenticated: true, memberId: '1', kiwoomConnectionStatus: 'DISCONNECTED' })
    await router.push('/stocks/000660')
    expect(router.currentRoute.value.name).toBe('kiwoom-connection')

    vi.mocked(getSession).mockResolvedValue({ authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED' })
    for (const stockCode of ['005930', '000660']) {
      const href = router.resolve({ name: 'stock-detail', params: { stockCode } }).href
      await router.push(href)
      expect(router.currentRoute.value.params.stockCode).toBe(stockCode)
      await router.push('/')
      await router.push(href)
      expect(router.currentRoute.value.params.stockCode).toBe(stockCode)
    }
  })

  it('세션 응답이 올 때까지 보호 화면으로 이동하지 않는다', async () => {
    await router.push('/')
    let finish!: (session: Awaited<ReturnType<typeof getSession>>) => void
    vi.mocked(getSession).mockReturnValueOnce(new Promise((resolve) => { finish = resolve }))

    const entering = router.push('/trade')
    await vi.waitFor(() => expect(getSession).toHaveBeenCalledOnce())
    expect(router.currentRoute.value.name).toBe('home')

    finish({ authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED' })
    await entering
    expect(router.currentRoute.value.name).toBe('trade')
  })

  it.each([
    { status: null, destination: 'login' },
    { status: 'DISCONNECTED', destination: 'kiwoom-connection' },
    { status: 'CONNECTED', destination: 'trade' },
  ] as const)('이전 확인이 교체되면 최신 $status 결과로 보호 경로를 판정한다', async ({ status, destination }) => {
    await router.push('/')
    const auth = useAuthStore()
    const connected: Session = { authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED' }
    auth.session = connected
    let finishOld!: (session: Session) => void
    let finishLatest!: (session: Session) => void
    vi.mocked(getSession)
      .mockReturnValueOnce(new Promise(resolve => { finishOld = resolve }))
      .mockReturnValueOnce(new Promise(resolve => { finishLatest = resolve }))
      .mockResolvedValue({ ...connected, kiwoomConnectionStatus: status })

    const old = auth.refreshAfterPending()
    const entering = router.push('/trade')
    await flushPromises()
    const latest = auth.refreshAfterPending()
    finishOld(connected)
    await old
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('home')

    finishLatest({ authenticated: status !== null, memberId: status ? '1' : null, kiwoomConnectionStatus: status })
    await latest
    await entering
    expect(router.currentRoute.value.name).toBe(destination)
  })

  it('화면이 확인을 폐기하면 보호 경로가 세션을 새로 확인한다', async () => {
    await router.push('/')
    const auth = useAuthStore()
    const connected: Session = { authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED' }
    auth.session = connected
    let active = true
    let finish!: (session: Session) => void
    vi.mocked(getSession)
      .mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ authenticated: false, memberId: null, kiwoomConnectionStatus: null })
    const old = auth.refreshAfterPending(() => active)
    const entering = router.push('/trade')
    await flushPromises()
    active = false
    finish(connected)
    await old
    await entering
    expect(router.currentRoute.value.name).toBe('login')
    expect(getSession).toHaveBeenCalledTimes(2)
  })

  it('첫 로그인에서 건너뛴 회원은 다음 로그인 때 공개 홈으로 이동한다', async () => {
    const authenticated = { authenticated: true as const, memberId: '1', kiwoomConnectionStatus: 'DISCONNECTED' as const }
    vi.mocked(getSession).mockResolvedValue(authenticated)
    vi.mocked(login)
      .mockResolvedValueOnce({ ...authenticated, showKiwoomOnboarding: true })
      .mockResolvedValueOnce({ ...authenticated, showKiwoomOnboarding: false })
    const pinia = createPinia()
    setActivePinia(pinia)
    await router.push('/auth/login')
    const view = mount(RouterView, { global: { plugins: [pinia, router] } })

    async function submitLogin() {
      await flushPromises()
      await view.get('#login-email').setValue('member@example.test')
      await view.get('#login-password').setValue('local demo password')
      await view.get('form').trigger('submit')
    }

    try {
      await submitLogin()
      await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('kiwoom-onboarding'))
      await flushPromises()
      await view.get('a[href="/"]').trigger('click')
      await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('home'))

      await router.push('/auth/login')
      await submitLogin()
      await vi.waitFor(() => expect(router.currentRoute.value.name).toBe('home'))
      expect(login).toHaveBeenCalledTimes(2)
    } finally {
      view.unmount()
    }
  })
})
