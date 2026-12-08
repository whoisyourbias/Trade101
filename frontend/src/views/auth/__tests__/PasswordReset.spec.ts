import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import { confirmPasswordReset, requestPasswordReset, resetCsrf } from '@/api/auth'
import PasswordResetConfirmView from '../PasswordResetConfirmView.vue'
import PasswordResetRequestView from '../PasswordResetRequestView.vue'
import { ApiError } from '@/api/errors'

const router = vi.hoisted(() => ({ replace: vi.fn<(location: object) => Promise<void>>() }))
vi.mock('vue-router', () => ({ useRouter: () => router }))
vi.mock('@/api/auth', () => ({
  confirmPasswordReset: vi.fn<typeof confirmPasswordReset>(),
  resetCsrf: vi.fn<typeof resetCsrf>(),
  requestPasswordReset: vi.fn<typeof requestPasswordReset>(),
}))

it('재설정 링크를 주소에서 지우고 완료하면 로그인 상태를 정리한다', async () => {
  window.history.replaceState({}, '', '/auth/reset-password/confirm#token=reset-link')
  vi.mocked(confirmPasswordReset).mockResolvedValue({ message: '변경 완료' })
  const view = mount(PasswordResetConfirmView, { global: { plugins: [createPinia()], stubs: ['RouterLink'] } })

  expect(window.location.hash).toBe('')
  expect(confirmPasswordReset).not.toHaveBeenCalled()
  await view.get('#reset-password').setValue('replacement local password')
  await view.get('form').trigger('submit')
  await flushPromises()

  expect(confirmPasswordReset).toHaveBeenCalledWith('reset-link', 'replacement local password')
  expect(resetCsrf).toHaveBeenCalled()
  expect(router.replace).toHaveBeenCalledWith({ name: 'login', query: { reset: '1' } })
  expect((view.get('#reset-password').element as HTMLInputElement).value).toBe('')
})


it('무효 링크에서 메일 재요청 화면으로 돌아가 같은 접수 안내를 받는다', async () => {
  window.history.replaceState({}, '', '/auth/reset-password/confirm#token=expired-link')
  vi.mocked(confirmPasswordReset).mockRejectedValueOnce(new ApiError('AUTH_LINK_INVALID', '링크를 다시 요청해 주세요.'))
  const link = { props: ['to'], template: '<a><slot /></a>' }
  const form = mount(PasswordResetConfirmView, {
    global: { plugins: [createPinia()], stubs: { RouterLink: link } },
  })
  await form.get('#reset-password').setValue('replacement local password')
  await form.get('form').trigger('submit')
  await flushPromises()

  expect(form.get('[role="alert"]').text()).toContain('다시 요청')
  expect(form.getComponent(link).props('to')).toEqual({ name: 'password-reset' })
  form.unmount()

  vi.mocked(requestPasswordReset).mockResolvedValueOnce({ message: '입력한 주소로 보낼 수 있으면 메일을 보냈습니다.' })
  const request = mount(PasswordResetRequestView, { global: { stubs: ['RouterLink'] } })
  await request.get('#reset-email').setValue('member@example.test')
  await request.get('form').trigger('submit')
  await flushPromises()

  expect(requestPasswordReset).toHaveBeenCalledWith('member@example.test')
  expect(request.get('[role="status"]').text()).toContain('보낼 수 있으면')
  request.unmount()
})
