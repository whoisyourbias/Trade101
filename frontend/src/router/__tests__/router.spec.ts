import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { getSession } from '@/api/auth'
import router from '../index'

vi.mock('@/api/auth', () => ({ getSession: vi.fn<typeof getSession>() }))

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

  it('로그인과 계좌 연결 상태에 따라 개인 화면 진입을 안내한다', async () => {
    vi.mocked(getSession).mockResolvedValueOnce({ authenticated: false, memberId: null, kiwoomConnectionStatus: null })
    await router.push('/trade')
    expect(router.currentRoute.value.name).toBe('login')

    vi.mocked(getSession).mockResolvedValue({ authenticated: true, memberId: '1', kiwoomConnectionStatus: 'DISCONNECTED' })
    await router.push('/trade')
    expect(router.currentRoute.value.name).toBe('kiwoom-connection')

    vi.mocked(getSession).mockResolvedValue({ authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED' })
    await router.push('/trade')
    expect(router.currentRoute.value.name).toBe('trade')
  })
})
