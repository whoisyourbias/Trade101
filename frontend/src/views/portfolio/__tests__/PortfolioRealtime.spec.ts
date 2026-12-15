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
})

function mountPortfolio() {
  view = mount(PortfolioView, { global: { plugins: [pinia] } })
}
afterEach(() => view.unmount())

function ready() {
  emit({ event: 'stock-detail-stream', data: '{"streamEpoch":"10000000-abcd-abcd-abcd-100000000000"}' })
}
function holdingChanged() {
  emit({ event: 'holding-update', data: '{"stockCode":"005930","holdingQuantity":10}' })
}

it('첫 연결과 키움 복구를 구분하고 새 알림과 예수금 실패를 별도로 처리한다', async () => {
  mountPortfolio()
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
  mountPortfolio()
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
  mountPortfolio()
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


it.each(['balance', 'deposit'] as const)('%s 첫 조회가 중단되면 미완료 영역만 다시 조회한다', async (area) => {
  const initialBalance = deferred<typeof balancePage>()
  const initialDeposit = deferred<typeof deposit>()
  if (area === 'balance') vi.mocked(account.getBalance).mockReturnValueOnce(initialBalance.promise)
  else vi.mocked(account.getDeposit).mockReturnValueOnce(initialDeposit.promise)
  mountPortfolio()
  ready()
  await flushPromises()

  const session = deferred<typeof connected>()
  vi.mocked(getSession).mockReturnValueOnce(session.promise)
  useMemberSseStore(pinia).reconnect()
  await flushPromises()
  expect(view.text()).not.toContain('2,000,000원')
  expect(account.getBalance).toHaveBeenCalledOnce()
  expect(account.getDeposit).toHaveBeenCalledOnce()

  session.resolve(connected)
  await flushPromises()
  expect(view.text()).toContain('2,000,000원')
  expect(account.getBalance).toHaveBeenCalledTimes(area === 'balance' ? 2 : 1)
  expect(account.getDeposit).toHaveBeenCalledTimes(area === 'deposit' ? 2 : 1)
  initialBalance.resolve({ ...balancePage, summary: { ...balancePage.summary, totalEvaluationAmount: 1 } })
  initialDeposit.resolve(deposit)
  await flushPromises()
  expect(view.text()).toContain('2,000,000원')
})

it('이미 알림이 중단된 화면에 진입해도 회원 확인 뒤 첫 잔고를 표시한다', async () => {
  const store = useMemberSseStore(pinia)
  const release = store.listen(() => {})
  store.reconnect()
  const session = deferred<typeof connected>()
  vi.mocked(getSession).mockReturnValueOnce(session.promise)
  try {
    mountPortfolio()
    await flushPromises()
    expect(view.text()).toContain('로그인 상태 확인 중')
    expect(view.text()).not.toContain('2,000,000원')
    session.resolve(connected)
    await flushPromises()
    expect(view.text()).toContain('2,000,000원')
  } finally {
    release()
  }
})

it('중간 연결 성공 없이 다시 끊기면 먼저 시작한 세션 확인을 폐기한다', async () => {
  vi.useFakeTimers()
  try {
    const firstStream = deferred<void>()
    const secondStream = deferred<void>()
    const firstSession = deferred<typeof connected>()
    const latestSession = deferred<typeof connected>()
    vi.mocked(readMemberStream)
      .mockImplementationOnce((_signal, callback) => {
        emit = callback
        return firstStream.promise
      })
      .mockReturnValueOnce(secondStream.promise)
    mountPortfolio()
    ready()
    await flushPromises()
    expect(view.text()).toContain('2,000,000원')

    vi.mocked(getSession).mockReturnValueOnce(firstSession.promise)
    firstStream.resolve(undefined)
    await vi.advanceTimersByTimeAsync(1_000)
    expect(readMemberStream).toHaveBeenCalledTimes(2)
    expect(useMemberSseStore(pinia).status).toBe('interrupted')
    expect(view.text()).not.toContain('2,000,000원')

    secondStream.resolve(undefined)
    await flushPromises()
    expect(useMemberSseStore(pinia).status).toBe('interrupted')
    vi.mocked(getSession).mockReturnValueOnce(latestSession.promise)
    firstSession.resolve(connected)
    await flushPromises()
    expect(view.text()).toContain('로그인 상태 확인 중')
    expect(view.text()).not.toContain('2,000,000원')

    latestSession.resolve(connected)
    await flushPromises()
    expect(view.text()).toContain('2,000,000원')
  } finally {
    vi.useRealTimers()
  }
})
