import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import { confirmPasswordReset, resetCsrf } from '@/api/auth'
import PasswordResetConfirmView from '../PasswordResetConfirmView.vue'

const router = vi.hoisted(() => ({ replace: vi.fn<(location: object) => Promise<void>>() }))
vi.mock('vue-router', () => ({ useRouter: () => router }))
vi.mock('@/api/auth', () => ({
  confirmPasswordReset: vi.fn<typeof confirmPasswordReset>(),
  resetCsrf: vi.fn<typeof resetCsrf>(),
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
