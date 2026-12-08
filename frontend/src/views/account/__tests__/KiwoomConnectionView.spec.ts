import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { ApiError } from '@/api/errors'
import { connect, disconnect, getConnection } from '@/api/kiwoomConnection'
import KiwoomConnectionView from '../KiwoomConnectionView.vue'

vi.mock('vue-router', () => ({ useRouter: () => ({}) }))
vi.mock('@/api/kiwoomConnection', () => ({
  connect: vi.fn<typeof connect>(),
  disconnect: vi.fn<typeof disconnect>(),
  getConnection: vi.fn<typeof getConnection>(),
}))

beforeEach(() => vi.resetAllMocks())
afterEach(() => vi.unstubAllGlobals())

it('외부 IP를 복사하고 실패한 교체는 기존 연결을 유지하며 입력값을 지운다', async () => {
  const writeText = vi.fn<(text: string) => Promise<void>>()
  vi.stubGlobal('navigator', { clipboard: { writeText } })
  vi.mocked(getConnection).mockResolvedValue({ status: 'CONNECTED', serverEgressIp: '192.0.2.10' })
  vi.mocked(connect).mockRejectedValue(new ApiError('KIWOOM_IP_UNREGISTERED', 'IP 미등록', 403))
  const view = mount(KiwoomConnectionView, { global: { plugins: [createPinia()] } })
  await flushPromises()

  await view.get('code + button').trigger('click')
  expect(writeText).toHaveBeenCalledWith('192.0.2.10')
  await view.get('#kiwoom-app-key').setValue('candidate-app')
  await view.get('#kiwoom-secret-key').setValue('candidate-secret')
  await view.get('#kiwoom-current-password').setValue('local password')
  await view.get('form').trigger('submit')
  await flushPromises()

  expect(connect).toHaveBeenCalledWith({
    appKey: 'candidate-app',
    secretKey: 'candidate-secret',
    currentPassword: 'local password',
  })
  expect(view.get('strong').text()).toBe('연결됨')
  expect(view.get('[role=alert]').text()).toContain('허용 IP')
  for (const input of view.findAll('input')) expect(input.element.value).toBe('')
})

it('삭제에는 현재 비밀번호를 보내고 미연결 상태를 표시한다', async () => {
  vi.mocked(getConnection).mockResolvedValue({ status: 'CONNECTED', serverEgressIp: '' })
  vi.mocked(disconnect).mockResolvedValue({ status: 'DISCONNECTED' })
  const view = mount(KiwoomConnectionView, { global: { plugins: [createPinia()] } })
  await flushPromises()

  await view.get('button[aria-pressed=false]').trigger('click')
  await view.get('#kiwoom-current-password').setValue('local password')
  await view.get('form').trigger('submit')
  await flushPromises()

  expect(disconnect).toHaveBeenCalledWith('local password')
  expect(view.get('strong').text()).toBe('미연결')
})
