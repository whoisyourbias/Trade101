import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { ApiError } from '@/api/errors'
import { connect, disconnect, getConnection } from '@/api/kiwoomConnection'
import { useAuthStore } from '@/stores/auth'
import KiwoomConnectionView from '../KiwoomConnectionView.vue'

const { replace } = vi.hoisted(() => ({ replace: vi.fn<(route: object) => Promise<void>>() }))

vi.mock('vue-router', () => ({ useRouter: () => ({ replace }) }))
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

it.each([
  ['KIWOOM_CREDENTIAL_INVALID', 400, '모의투자용 앱키'],
  ['KIWOOM_UPSTREAM_ERROR', 502, '잠시 후 다시 시도'],
  ['KIWOOM_CONNECTION_CONFLICT', 409, '현재 연결 상태'],
  ['REAUTHENTICATION_FAILED', 403, '현재 비밀번호'],
  ['CSRF_INVALID', 403, '다시 제출'],
])('변경 실패 %s는 다음 행동을 안내하고 비밀 입력을 지운다', async (code, status, notice) => {
  vi.mocked(getConnection).mockResolvedValue({ status: 'CONNECTED', serverEgressIp: '' })
  vi.mocked(connect).mockRejectedValue(new ApiError(code, 'candidate-secret', status))
  const view = mount(KiwoomConnectionView, { global: { plugins: [createPinia()] } })
  await flushPromises()

  await fillConnection(view)
  await view.get('form').trigger('submit')
  await flushPromises()

  expect(view.get('[role=alert]').text()).toContain(notice)
  expect(view.get('strong').text()).toBe('연결됨')
  expect(view.text()).not.toContain('candidate-secret')
  expect(replace).not.toHaveBeenCalled()
  for (const input of view.findAll('input')) expect(input.element.value).toBe('')
  for (const storage of [window.sessionStorage, window.localStorage]) {
    expect(Object.values(storage).join(' ')).not.toMatch(/candidate-secret|local password/)
  }
})

it('만료된 세션의 첫 제출에서 새 로그인을 안내한다', async () => {
  vi.mocked(getConnection).mockResolvedValue({ status: 'DISCONNECTED', serverEgressIp: '' })
  vi.mocked(connect).mockRejectedValue(new ApiError('AUTH_REQUIRED', '로그인 필요', 401))
  const view = mount(KiwoomConnectionView, { global: { plugins: [createPinia()] } })
  await flushPromises()

  await fillConnection(view)
  await view.get('form').trigger('submit')
  await flushPromises()

  expect(replace).toHaveBeenCalledExactlyOnceWith({ name: 'login', query: { next: 'kiwoom-connection' } })
})

it('처리 중 같은 폼을 다시 제출해도 키 검증은 한 번만 요청한다', async () => {
  vi.mocked(getConnection).mockResolvedValue({ status: 'DISCONNECTED', serverEgressIp: '' })
  let complete!: (value: { status: 'CONNECTED' }) => void
  vi.mocked(connect).mockImplementation(() => new Promise((resolve) => { complete = resolve }))
  const view = mount(KiwoomConnectionView, { global: { plugins: [createPinia()] } })
  await flushPromises()

  await fillConnection(view)
  await view.get('form').trigger('submit')
  await view.get('form').trigger('submit')

  expect(connect).toHaveBeenCalledTimes(1)
  expect(view.get('button[type=submit]').attributes('disabled')).toBeDefined()
  complete({ status: 'CONNECTED' })
  await flushPromises()
  expect(view.get('strong').text()).toBe('연결됨')
})

it.each([
  ['DISCONNECTED', 'CONNECTED', '연결됨'],
  ['CONNECTED', 'CONNECTED', '연결됨'],
  ['DISCONNECTED', 'DISCONNECTED', '미연결'],
] as const)('응답 유실 후 %s → %s 저장 상태를 조회한다', async (initial, refreshed, label) => {
  vi.mocked(getConnection)
    .mockResolvedValueOnce({ status: initial, serverEgressIp: '' })
    .mockResolvedValueOnce({ status: refreshed, serverEgressIp: '' })
  vi.mocked(connect).mockRejectedValue(new ApiError('NETWORK_ERROR', '응답 유실'))
  const pinia = createPinia()
  const auth = useAuthStore(pinia)
  auth.session = { authenticated: true, memberId: '1', kiwoomConnectionStatus: initial }
  const view = mount(KiwoomConnectionView, { global: { plugins: [pinia] } })
  await flushPromises()

  await fillConnection(view)
  await view.get('form').trigger('submit')
  await flushPromises()

  expect(connect).toHaveBeenCalledOnce()
  expect(getConnection).toHaveBeenCalledTimes(2)
  expect(view.get('strong').text()).toBe(label)
  expect(auth.session.kiwoomConnectionStatus).toBe(refreshed)
  expect(view.get('[role=alert]').text()).toContain('새로 조회한 연결 상태')
  expect(view.text()).not.toContain('계좌가 연결되었습니다.')
})

it('변경 응답과 저장 상태를 모두 조회하지 못하면 상태 확인을 안내한다', async () => {
  vi.mocked(getConnection)
    .mockResolvedValueOnce({ status: 'CONNECTED', serverEgressIp: '' })
    .mockRejectedValueOnce(new ApiError('NETWORK_ERROR', '서비스에 연결할 수 없습니다.'))
  vi.mocked(connect).mockRejectedValue(new ApiError('UNKNOWN_ERROR', '게이트웨이 타임아웃', 504))
  const view = mount(KiwoomConnectionView, { global: { plugins: [createPinia()] } })
  await flushPromises()

  await fillConnection(view)
  await view.get('form').trigger('submit')
  await flushPromises()

  expect(connect).toHaveBeenCalledOnce()
  expect(getConnection).toHaveBeenCalledTimes(2)
  expect(view.get('[role=alert]').text()).toContain('저장 결과를 확인하지 못했습니다')
  expect(view.find('strong').exists()).toBe(false)
})

async function fillConnection(view: ReturnType<typeof mount>) {
  await view.get('#kiwoom-app-key').setValue('candidate-app')
  await view.get('#kiwoom-secret-key').setValue('candidate-secret')
  await view.get('#kiwoom-current-password').setValue('local password')
}
