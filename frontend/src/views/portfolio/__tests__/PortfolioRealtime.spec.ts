import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import * as account from '@/api/account'
import { getSession } from '@/api/auth'
import { ApiError } from '@/api/errors'
import { readMemberStream } from '@/api/memberSse'
import { useAuthStore } from '@/stores/auth'
import { useMemberSseStore } from '@/stores/memberSse'
import PortfolioView from '../PortfolioView.vue'
import { balancePage, connected, deferred, deposit } from './fixtures'

vi.mock('@/api/account')
vi.mock('@/api/auth')
vi.mock('@/api/memberSse')
vi.mock('vue-router', () => ({ useRouter: () => ({ replace: () => Promise.resolve() }) }))

let pinia: ReturnType<typeof createPinia>
let view: ReturnType<typeof mount>
let emit: Parameters<typeof readMemberStream>[1]

beforeEach(() => {
  vi.resetAllMocks()
  pinia = createPinia()
  useAuthStore(pinia).session = connected
  vi.mocked(readMemberStream).mockImplementation((_signal, callback) => {
    emit = callback
    return new Promise<void>(() => {})
  })
  vi.mocked(account.getBalance).mockResolvedValue(balancePage)
  vi.mocked(account.getDeposit).mockResolvedValue(deposit)
  vi.mocked(getSession).mockResolvedValue(connected)
  view = mount(PortfolioView, { global: { plugins: [pinia] } })
})
afterEach(() => view.unmount())

function ready() {
  emit({ event: 'stock-detail-stream', data: '{"streamEpoch":"10000000-abcd-abcd-abcd-100000000000"}' })
}
function holdingChanged() {
  emit({ event: 'holding-update', data: '{"stockCode":"005930","holdingQuantity":10}' })
}

it('첫 연결과 키움 복구를 구분하고 새 알림과 예수금 실패를 별도로 처리한다', async () => {
  ready()
  await flushPromises()
  expect(view.text()).not.toContain('잔고를 다시 조회해 주세요.')
  emit({ event: 'realtime-status', data: '{"status":"RECOVERING"}' })
  await flushPromises()
  expect(view.text()).toContain('잔고 변경 알림이 중단되었습니다.')
  expect(view.text()).toContain('2,000,000원')
  expect(getSession).not.toHaveBeenCalled()
  emit({ event: 'realtime-status', data: '{"status":"READY"}' })
  await flushPromises()
  expect(view.text()).not.toContain('잔고 변경 알림이 중단되었습니다.')
  expect(view.text()).toContain('잔고를 다시 조회해 주세요.')

  const balance = deferred<typeof balancePage>()
  vi.mocked(account.getBalance).mockReturnValueOnce(balance.promise)
  await view.get('[data-testid="refresh-all"]').trigger('click')
  holdingChanged()
  balance.resolve(balancePage)
  await flushPromises()
  expect(view.text()).toContain('잔고를 다시 조회해 주세요.')
  expect(view.text()).toContain('-2.35%')

  vi.mocked(account.getDeposit).mockRejectedValueOnce(new ApiError('NETWORK_ERROR', '예수금 조회 실패'))
  await view.get('[data-testid="refresh-all"]').trigger('click')
  await flushPromises()
  expect(view.text()).not.toContain('잔고를 다시 조회해 주세요.')
})

it('중단 이전 확인 응답으로 금액을 복원하지 않고 새 응답을 기다린다', async () => {
  ready()
  await flushPromises()
  const auth = useAuthStore(pinia)
  const old = deferred<typeof connected>()
  const fresh = deferred<typeof connected>()
  vi.mocked(getSession).mockReturnValueOnce(old.promise).mockReturnValueOnce(fresh.promise)
  const previous = auth.refresh()
  useMemberSseStore(pinia).reconnect()
  await flushPromises()
  expect(view.text()).not.toContain('2,000,000원')
  expect(view.find('[data-testid="refresh-all"]').exists()).toBe(false)
  old.resolve(connected)
  await previous
  await flushPromises()
  expect(getSession).toHaveBeenCalledTimes(2)
  expect(view.text()).not.toContain('2,000,000원')
  fresh.resolve(connected)
  await flushPromises()
  expect(view.text()).toContain('2,000,000원')
  expect(view.text()).toContain('잔고를 다시 조회해 주세요.')
})

it('세션 실패와 추가 중단 뒤에는 새 요청으로 확인하며 다른 회원의 요약만 표시한다', async () => {
  ready()
  await flushPromises()
  const auth = useAuthStore(pinia)
  const stream = useMemberSseStore(pinia)
  vi.mocked(getSession).mockRejectedValueOnce(new Error('network'))
  stream.reconnect()
  await flushPromises()
  expect(view.text()).not.toContain('2,000,000원')

  const delayed = deferred<typeof connected>()
  vi.mocked(getSession).mockReturnValueOnce(delayed.promise)
  await view.get('[data-testid="retry-session"]').trigger('click')
  ready()
  stream.reconnect()
  await flushPromises()
  expect(view.text()).not.toContain('2,000,000원')
  vi.mocked(getSession).mockResolvedValue({ ...connected, memberId: '2' })
  vi.mocked(account.getBalance).mockResolvedValue({
    ...balancePage,
    summary: { ...balancePage.summary, totalEvaluationAmount: 3000000 },
  })
  delayed.resolve(connected)
  await flushPromises()
  expect(auth.session.memberId).toBe('2')
  expect(view.text()).not.toContain('2,000,000원')
  expect(view.text()).toContain('3,000,000원')
})
