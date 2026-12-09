import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { confirmSignup, requestSignup } from '@/api/auth'
import SignupView from '../SignupView.vue'
import EmailVerificationView from '../EmailVerificationView.vue'

const router = vi.hoisted(() => ({ replace: vi.fn<(location: object) => Promise<void>>() }))
vi.mock('vue-router', () => ({ useRouter: () => router }))
vi.mock('@/api/auth', () => ({
  requestSignup: vi.fn<typeof requestSignup>(),
  confirmSignup: vi.fn<typeof confirmSignup>(),
  resendSignup: vi.fn<typeof requestSignup>(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  window.history.replaceState({}, '', '/')
})

describe('가입 메일 흐름', () => {
  it('가입을 요청하면 공통 접수 안내를 표시한다', async () => {
    vi.mocked(requestSignup).mockResolvedValue({ message: '가입 확인 메일을 보내드립니다.' })
    const view = mount(SignupView, { global: { stubs: ['RouterLink'] } })
    await view.get('#signup-email').setValue('local@example.test')
    await view.get('form').trigger('submit')
    await flushPromises()

    expect(requestSignup).toHaveBeenCalledWith('local@example.test')
    expect(view.get('[role=status]').text()).toContain('가입 확인 메일')
  })

  it('메일 링크의 토큰을 주소에서 지우고 제출할 때만 확인한다', async () => {
    window.history.replaceState({}, '', '/auth/verify-email#token=test-link')
    vi.mocked(confirmSignup).mockResolvedValue({ message: '확인 완료' })
    const view = mount(EmailVerificationView, { global: { stubs: ['RouterLink'] } })

    expect(window.location.hash).toBe('')
    expect(confirmSignup).not.toHaveBeenCalled()
    await view.get('#signup-password').setValue('local demo password')
    await view.get('form').trigger('submit')
    await flushPromises()

    expect(confirmSignup).toHaveBeenCalledWith('test-link', 'local demo password')
    expect((view.get('#signup-password').element as HTMLInputElement).value).toBe('')
    expect(router.replace).toHaveBeenCalledWith({ name: 'login', query: { confirmed: '1' } })
  })
})
