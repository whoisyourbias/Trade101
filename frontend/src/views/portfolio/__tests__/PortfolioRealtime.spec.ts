import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import type { Router } from 'vue-router'
import * as account from '@/api/account'
import { getSession } from '@/api/auth'
import { ApiError } from '@/api/errors'
import { readMemberStream } from '@/api/memberSse'
import type { Session } from '@/types/auth'
import { useAuthStore } from '@/stores/auth'
import { useMemberSseStore } from '@/stores/memberSse'
import PortfolioView from '../PortfolioView.vue'
import { usePortfolio } from '../usePortfolio'
import { balancePage, connected, deferred, deposit } from './fixtures'

vi.mock('@/api/account')
vi.mock('@/api/auth')
vi.mock('@/api/memberSse')
const { replace } = vi.hoisted(() => ({ replace: vi.fn<Router['replace']>() }))
vi.mock('vue-router', () => ({ useRouter: () => ({ replace }) }))

let pinia: ReturnType<typeof createPinia>
let view: ReturnType<typeof mount>
let emit: Parameters<typeof readMemberStream>[1]
const cashSelector = 'section[aria-labelledby="portfolio-cash"]'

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
  expect(view.find(cashSelector).exists()).toBe(false)
  expect(view.find('[data-testid="refresh-all"]').exists()).toBe(false)
  old.resolve(connected)
  await previous
  await flushPromises()
  expect(getSession).toHaveBeenCalledTimes(2)
  expect(view.text()).not.toContain('2,000,000원')
  expect(view.find(cashSelector).exists()).toBe(false)
  fresh.resolve(connected)
  await flushPromises()
  expect(view.text()).toContain('2,000,000원')
  expect(view.get(cashSelector).text()).toContain('1,000,000원')
  expect(view.get(`${cashSelector} time`).attributes('datetime')).toBe(deposit.queriedAt)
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
  initialDeposit.resolve({ ...deposit, depositAmount: 9999999 })
  await flushPromises()
  expect(view.text()).toContain('2,000,000원')
  expect(view.get(cashSelector).text()).toContain('1,000,000원')
  expect(view.get(cashSelector).text()).not.toContain('9,999,999원')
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

const inactiveSessions = [
  {
    label: '비로그인',
    session: { authenticated: false, memberId: null, kiwoomConnectionStatus: null },
    destination: { name: 'login', query: { next: 'portfolio' } },
  },
  {
    label: '미연결',
    session: { ...connected, kiwoomConnectionStatus: 'DISCONNECTED' },
    destination: { name: 'kiwoom-connection' },
  },
] satisfies { label: string, session: Session, destination: object }[]

it.each(inactiveSessions)('이전 $label 응답을 기다리는 동안 이동하거나 계좌를 지우지 않는다', async ({ session }) => {
  mountPortfolio()
  ready()
  await flushPromises()
  const old = deferred<Session>()
  const fresh = deferred<Session>()
  vi.mocked(getSession).mockReturnValueOnce(old.promise).mockReturnValueOnce(fresh.promise)
  const previous = useAuthStore(pinia).refresh()
  useMemberSseStore(pinia).reconnect()

  old.resolve(session)
  await previous
  await flushPromises()
  expect(replace).not.toHaveBeenCalled()
  expect(view.text()).toContain('로그인 상태 확인 중')
  expect(view.text()).not.toContain('2,000,000원')

  fresh.resolve(connected)
  await flushPromises()
  expect(view.text()).toContain('2,000,000원')
  expect(account.getBalance).toHaveBeenCalledOnce()
  expect(account.getDeposit).toHaveBeenCalledOnce()
})

it.each(inactiveSessions)('최신 $label 응답에 해당하는 화면으로 이동한다', async ({ session, destination }) => {
  mountPortfolio()
  ready()
  await flushPromises()
  vi.mocked(getSession).mockResolvedValueOnce(session)
  useMemberSseStore(pinia).reconnect()
  await flushPromises()
  expect(replace).toHaveBeenCalledExactlyOnceWith(destination)
  expect(view.text()).not.toContain('2,000,000원')
})

it('화면이 닫힌 뒤 세션 확인 응답을 공유 상태에 반영하지 않는다', async () => {
  const parent = mount({ components: { PortfolioView }, props: ['visible'], template: '<PortfolioView v-if="visible" />' }, {
    props: { visible: true },
    global: { plugins: [pinia] },
  })
  view = parent
  ready()
  await flushPromises()
  const delayed = deferred<Session>()
  vi.mocked(getSession).mockReturnValueOnce(delayed.promise)
  useMemberSseStore(pinia).reconnect()
  await parent.setProps({ visible: false })
  delayed.resolve(inactiveSessions[0]!.session)
  await flushPromises()
  expect(useAuthStore(pinia).session).toEqual(connected)
  expect(replace).not.toHaveBeenCalled()
})

const interruptedRefreshNotice = '전체 새로고침이 중단되었습니다.'
const updatedBalance = {
  ...balancePage,
  summary: { ...balancePage.summary, totalEvaluationAmount: 3000000 },
  queriedAt: '2026-12-13T00:05:00Z',
}
const updatedDeposit = { ...deposit, depositAmount: 900000, queriedAt: '2026-12-13T00:06:00Z' }

async function startRefreshDuringInterruption() {
  mountPortfolio()
  ready()
  await flushPromises()
  const stream = useMemberSseStore(pinia)
  stream.reconnect()
  await flushPromises()

  const balanceReply = deferred<typeof balancePage>()
  const depositReply = deferred<typeof deposit>()
  vi.mocked(account.getBalance).mockReturnValueOnce(balanceReply.promise)
  vi.mocked(account.getDeposit).mockReturnValueOnce(depositReply.promise)
  await view.get('[data-testid="refresh-all"]').trigger('click')
  expect(account.getBalance).toHaveBeenCalledTimes(2)
  expect(account.getDeposit).toHaveBeenCalledTimes(2)
  return { stream, balanceReply, depositReply }
}

it.each(['neither', 'balance', 'deposit'] as const)(
  '%s 완료 뒤 알림이 복구되면 미완료 영역만 중단하고 수동 재시도를 제공한다',
  async (completed) => {
    const { balanceReply, depositReply } = await startRefreshDuringInterruption()
    if (completed === 'balance') balanceReply.resolve(updatedBalance)
    if (completed === 'deposit') depositReply.resolve(updatedDeposit)
    await flushPromises()

    const balanceSignal = vi.mocked(account.getBalance).mock.calls[1]?.[1]
    const depositSignal = vi.mocked(account.getDeposit).mock.calls[1]?.[0]
    ready()
    await flushPromises()
    expect(balanceSignal?.aborted).toBe(completed !== 'balance')
    expect(depositSignal?.aborted).toBe(completed !== 'deposit')
    balanceReply.resolve(updatedBalance)
    depositReply.resolve(updatedDeposit)
    await flushPromises()

    expect(view.text()).toContain(interruptedRefreshNotice)
    expect(view.get('time').attributes('datetime')).toBe(
      completed === 'balance' ? updatedBalance.queriedAt : balancePage.queriedAt,
    )
    expect(view.text()).toContain(completed === 'balance' ? '잔고 조회 완료' : '이전 조회')
    expect(account.getBalance).toHaveBeenCalledTimes(2)
    expect(account.getDeposit).toHaveBeenCalledTimes(2)

    await view.get('[data-testid="refresh-all"]').trigger('click')
    await flushPromises()
    expect(view.text()).not.toContain(interruptedRefreshNotice)
    expect(account.getBalance).toHaveBeenCalledTimes(3)
    expect(account.getDeposit).toHaveBeenCalledTimes(3)
  },
)

it.each(['failure', 'another interruption'] as const)(
  '%s 뒤 같은 회원이 확인되면 중단 안내와 이전 조회 시각을 복원한다',
  async (reason) => {
    const { stream } = await startRefreshDuringInterruption()
    const recovery = deferred<Session>()
    const latest = deferred<Session>()
    vi.mocked(getSession).mockReturnValueOnce(recovery.promise).mockReturnValueOnce(latest.promise)
    ready()
    await flushPromises()
    expect(view.text()).toContain('로그인 상태 확인 중')
    expect(view.text()).not.toContain('2,000,000원')
    expect(view.find('[data-testid="refresh-all"]').exists()).toBe(false)

    if (reason === 'failure') {
      recovery.reject(new Error('network'))
      await flushPromises()
      await view.get('[data-testid="retry-session"]').trigger('click')
    } else {
      stream.reconnect()
      recovery.resolve(connected)
    }
    await flushPromises()
    expect(view.text()).not.toContain(interruptedRefreshNotice)
    expect(view.text()).toContain('로그인 상태 확인 중')
    expect(view.find('[data-testid="refresh-all"]').exists()).toBe(false)

    latest.resolve(connected)
    await flushPromises()
    expect(view.text()).toContain(interruptedRefreshNotice)
    expect(view.get('time').attributes('datetime')).toBe(balancePage.queriedAt)
    expect(account.getBalance).toHaveBeenCalledTimes(2)
    expect(account.getDeposit).toHaveBeenCalledTimes(2)
  },
)

it('새 회원이 확인되면 중단 안내와 이전 회원의 조회를 폐기한다', async () => {
  const { balanceReply } = await startRefreshDuringInterruption()
  const newMemberBalance = deferred<typeof balancePage>()
  vi.mocked(getSession).mockResolvedValueOnce({ ...connected, memberId: '2' })
  vi.mocked(account.getBalance).mockReturnValueOnce(newMemberBalance.promise)
  ready()
  await flushPromises()
  balanceReply.resolve(balancePage)
  await flushPromises()
  expect(view.text()).not.toContain('2,000,000원')
  expect(view.text()).not.toContain(interruptedRefreshNotice)

  newMemberBalance.resolve(updatedBalance)
  await flushPromises()
  expect(view.text()).toContain('3,000,000원')
  expect(view.text()).not.toContain(interruptedRefreshNotice)
})


it.each(['completed', 'pending'] as const)('예수금 조회가 %s 상태에서 중단되면 시각과 이전 조회 상태를 보존한다', async (status) => {
  let portfolio!: ReturnType<typeof usePortfolio>
  const harness = defineComponent({
    setup() {
      portfolio = usePortfolio()
      portfolio.connectRealtime()
      return () => h('div')
    },
  })
  view = mount(harness, { global: { plugins: [pinia] } })
  ready()
  await flushPromises()
  useMemberSseStore(pinia).reconnect()
  await flushPromises()

  const pendingBalance = deferred<typeof balancePage>()
  const pendingDeposit = deferred<typeof deposit>()
  vi.mocked(account.getBalance).mockReturnValueOnce(pendingBalance.promise)
  vi.mocked(account.getDeposit).mockReturnValueOnce(pendingDeposit.promise)
  const refresh = portfolio.refreshAll()
  if (status === 'completed') pendingDeposit.resolve(updatedDeposit)
  await flushPromises()
  ready()
  await flushPromises()

  pendingBalance.resolve(updatedBalance)
  pendingDeposit.resolve(updatedDeposit)
  await refresh
  expect(portfolio.deposit.result).toEqual(status === 'completed' ? updatedDeposit : deposit)
  expect(portfolio.deposit.stale).toBe(status === 'pending')
})


it('복구 중 취소된 잔고 단독 재시도를 같은 회원 확인 뒤 다시 제공한다', async () => {
  vi.mocked(account.getBalance).mockRejectedValueOnce(new ApiError('NETWORK_ERROR', '잔고 조회 실패'))
  mountPortfolio()
  ready()
  await flushPromises()
  useMemberSseStore(pinia).reconnect()
  await flushPromises()

  const canceled = deferred<typeof balancePage>()
  const session = deferred<Session>()
  vi.mocked(account.getBalance).mockReturnValueOnce(canceled.promise)
  vi.mocked(getSession).mockReturnValueOnce(session.promise)
  await view.get('[data-testid="retry-balance"]').trigger('click')
  ready()
  await flushPromises()
  expect(view.find('[data-testid="retry-balance"]').exists()).toBe(false)
  expect(vi.mocked(account.getBalance).mock.calls[1]?.[1]?.aborted).toBe(true)

  canceled.resolve(updatedBalance)
  session.resolve(connected)
  await flushPromises()
  expect(view.text()).not.toContain('3,000,000원')
  expect(account.getDeposit).toHaveBeenCalledOnce()
  expect(account.getBalance).toHaveBeenCalledTimes(2)

  await view.get('[data-testid="retry-balance"]').trigger('click')
  await flushPromises()
  expect(account.getBalance).toHaveBeenCalledTimes(3)
  expect(account.getBalance).toHaveBeenLastCalledWith(undefined, expect.any(AbortSignal))
  expect(account.getDeposit).toHaveBeenCalledOnce()
  expect(view.text()).toContain('2,000,000원')
})

it.each([
  { label: '최초 조회 실패', hasPrevious: false },
  { label: '이전 결과가 있는 재조회 실패', hasPrevious: true },
])('복구 중 취소된 예수금 단독 재시도를 같은 회원 확인 뒤 다시 제공한다: $label', async ({ hasPrevious }) => {
  const failure = new ApiError('NETWORK_ERROR', '예수금 조회 실패')
  if (!hasPrevious) vi.mocked(account.getDeposit).mockRejectedValueOnce(failure)
  mountPortfolio()
  ready()
  await flushPromises()
  if (hasPrevious) {
    vi.mocked(account.getDeposit).mockRejectedValueOnce(failure)
    await view.get('[data-testid="refresh-all"]').trigger('click')
    await flushPromises()
  }
  const balanceCalls = vi.mocked(account.getBalance).mock.calls.length
  useMemberSseStore(pinia).reconnect()
  await flushPromises()

  const canceled = deferred<typeof deposit>()
  const session = deferred<Session>()
  vi.mocked(account.getDeposit).mockReturnValueOnce(canceled.promise)
  vi.mocked(getSession).mockReturnValueOnce(session.promise)
  await view.get('[data-testid="retry-deposit"]').trigger('click')
  ready()
  await flushPromises()
  expect(view.find('[data-testid="retry-deposit"]').exists()).toBe(false)
  const depositCalls = vi.mocked(account.getDeposit).mock.calls
  expect(depositCalls[depositCalls.length - 1]?.[0]?.aborted).toBe(true)

  canceled.resolve({ ...deposit, depositAmount: 4000000, queriedAt: '2026-12-13T00:09:00Z' })
  session.resolve(connected)
  await flushPromises()
  const cash = view.get(cashSelector)
  expect(cash.text()).not.toContain('4,000,000원')
  expect(cash.get('[role="alert"]').text()).toBe('예수금 조회 실패')
  expect(cash.text().includes('1,000,000원')).toBe(hasPrevious)
  expect(cash.text().includes('이전 조회')).toBe(hasPrevious)
  expect(account.getBalance).toHaveBeenCalledTimes(balanceCalls)
  const callsBeforeRetry = depositCalls.length

  await cash.get('[data-testid="retry-deposit"]').trigger('click')
  await flushPromises()
  expect(account.getDeposit).toHaveBeenCalledTimes(callsBeforeRetry + 1)
  expect(account.getBalance).toHaveBeenCalledTimes(balanceCalls)
  expect(cash.find('[role="alert"]').exists()).toBe(false)
  expect(cash.text()).toContain('예수금 조회 완료')
})

const accountAccessFailures = [
  {
    label: '로그인 필요',
    error: new ApiError('AUTH_REQUIRED', '로그인이 필요합니다.', 401),
    latestRestriction: { ...connected, kiwoomConnectionStatus: 'DISCONNECTED' },
    destination: { name: 'kiwoom-connection' },
  },
  {
    label: '계좌 연결 필요',
    error: new ApiError('KIWOOM_CONNECTION_REQUIRED', '계좌 연결이 필요합니다.', 403),
    latestRestriction: { authenticated: false, memberId: null, kiwoomConnectionStatus: null },
    destination: { name: 'login', query: { next: 'portfolio' } },
  },
] satisfies { label: string; error: ApiError; latestRestriction: Session; destination: object }[]

async function triggerAccountAccessFailure(error: ApiError) {
  mountPortfolio()
  ready()
  await flushPromises()
  const session = deferred<Session>()
  vi.mocked(getSession).mockReturnValueOnce(session.promise)
  vi.mocked(account.getBalance).mockRejectedValueOnce(error)
  await view.get('[data-testid="refresh-all"]').trigger('click')
  await flushPromises()
  return session
}

it.each(accountAccessFailures)('$label 오류 뒤 같은 회원의 연결이 유효하면 화면을 유지한다', async ({ error }) => {
  const session = await triggerAccountAccessFailure(error)
  expect(view.find('[data-testid="refresh-all"]').exists()).toBe(false)
  expect(view.find('time').exists()).toBe(false)
  const latest = deferred<Session>()
  vi.mocked(getSession).mockReturnValueOnce(latest.promise)
  useMemberSseStore(pinia).reconnect()
  session.resolve(connected)
  await flushPromises()
  expect(view.find('[data-testid="refresh-all"]').exists()).toBe(false)
  expect(view.find('time').exists()).toBe(false)
  expect(replace).not.toHaveBeenCalled()

  latest.resolve(connected)
  await flushPromises()
  expect(replace).not.toHaveBeenCalled()
  expect(view.text()).toContain('계좌 조회가 중단되었습니다.')
  expect(view.find('time').exists()).toBe(false)

  useMemberSseStore(pinia).reconnect()
  await flushPromises()
  ready()
  await flushPromises()
  expect(account.getBalance).toHaveBeenCalledTimes(2)
  expect(account.getDeposit).toHaveBeenCalledTimes(2)
  expect(view.text()).toContain('계좌 조회가 중단되었습니다.')
  vi.mocked(account.getBalance).mockResolvedValueOnce(updatedBalance)
  await view.get('[data-testid="refresh-all"]').trigger('click')
  await flushPromises()
  expect(account.getBalance).toHaveBeenCalledTimes(3)
  expect(account.getDeposit).toHaveBeenCalledTimes(3)
  expect(view.get('time').attributes('datetime')).toBe(updatedBalance.queriedAt)
  expect(view.text()).not.toContain('계좌 조회가 중단되었습니다.')
})

it.each(accountAccessFailures)('$label 오류 뒤 최신 세션의 제한에 해당하는 화면으로 한 번 이동한다', async ({ error, latestRestriction, destination }) => {
  const session = await triggerAccountAccessFailure(error)
  expect(replace).not.toHaveBeenCalled()
  session.resolve(latestRestriction)
  await flushPromises()
  expect(replace).toHaveBeenCalledExactlyOnceWith(destination)
})

it('계좌 접근 재확인 실패 뒤 세션 확인만 다시 시도할 수 있다', async () => {
  const session = await triggerAccountAccessFailure(new ApiError('AUTH_REQUIRED', '로그인이 필요합니다.', 401))
  session.reject(new Error('network'))
  await flushPromises()
  expect(replace).not.toHaveBeenCalled()
  expect(view.find('time').exists()).toBe(false)
  expect(view.find('[data-testid="refresh-all"]').exists()).toBe(false)

  await view.get('[data-testid="retry-session"]').trigger('click')
  await flushPromises()
  expect(replace).not.toHaveBeenCalled()
  expect(view.get('[data-testid="refresh-all"]').isVisible()).toBe(true)
  expect(account.getBalance).toHaveBeenCalledTimes(2)
  expect(account.getDeposit).toHaveBeenCalledTimes(2)
})

it.each([
  { name: '로그아웃', session: { authenticated: false, memberId: null, kiwoomConnectionStatus: null } },
  { name: '계좌 연결 해제', session: { ...connected, kiwoomConnectionStatus: 'DISCONNECTED' } },
  { name: '회원 전환', session: { ...connected, memberId: '2' } },
] as const)('$name 후 이전 금액과 조회 시각을 다시 표시하지 않는다', async ({ session }) => {
  const outdated = deferred<typeof deposit>()
  const replacement = deferred<typeof deposit>()
  vi.mocked(account.getDeposit)
    .mockResolvedValueOnce(deposit)
    .mockReturnValueOnce(outdated.promise)
    .mockReturnValueOnce(replacement.promise)
  mountPortfolio()
  ready()
  await flushPromises()
  expect(view.get(cashSelector).text()).toContain('1,000,000원')

  await view.get('[data-testid="refresh-all"]').trigger('click')
  useAuthStore(pinia).session = session
  await flushPromises()
  expect(view.text()).not.toContain('1,000,000원')
  expect(view.find(`${cashSelector} time`).exists()).toBe(false)

  const hasConnectedAccount = session.authenticated && session.kiwoomConnectionStatus === 'CONNECTED'
  if (hasConnectedAccount) {
    replacement.resolve({ ...deposit, depositAmount: 4200000, queriedAt: '2026-12-15T02:30:00Z' })
    await flushPromises()
  }
  outdated.resolve({ ...deposit, depositAmount: 7654321 })
  await flushPromises()

  expect(view.text()).not.toContain('7,654,321원')
  expect(view.text().includes('4,200,000원')).toBe(hasConnectedAccount)
  expect(view.element.querySelector(`${cashSelector} time`)?.getAttribute('datetime'))
    .toBe(hasConnectedAccount ? '2026-12-15T02:30:00Z' : undefined)
})

it.each([
  new ApiError('UNAUTHORIZED', '로그인이 필요합니다.', 401),
  new ApiError('KIWOOM_CONNECTION_REQUIRED', '계좌 연결이 필요합니다.', 403),
])('예수금 접근 오류($code) 뒤 이전 예수금과 계좌 요약을 다시 표시하지 않는다', async (error) => {
  mountPortfolio()
  ready()
  await flushPromises()
  expect(view.get(cashSelector).text()).toContain('1,000,000원')
  const session = deferred<Session>()
  vi.mocked(getSession).mockReturnValueOnce(session.promise)
  vi.mocked(account.getDeposit).mockRejectedValueOnce(error)

  await view.get('[data-testid="refresh-all"]').trigger('click')
  await flushPromises()

  expect(view.find(cashSelector).exists()).toBe(false)
  expect(view.find('section[aria-labelledby="portfolio-summary"]').exists()).toBe(false)
  expect(view.text()).toContain('로그인 상태 확인 중')

  session.resolve(connected)
  await flushPromises()
  expect(view.text()).toContain('계좌 조회가 중단되었습니다.')
  expect(view.text()).not.toContain('1,000,000원')
  expect(view.text()).not.toContain('2,000,000원')
  expect(view.find(`${cashSelector} time`).exists()).toBe(false)
})

it('잔고 변경 알림 뒤에도 더 보기를 허용하고 변경 전후가 섞일 수 있음을 안내한다', async () => {
  mountPortfolio()
  ready()
  await flushPromises()
  holdingChanged()
  await flushPromises()
  expect(view.text()).toContain('잔고를 다시 조회해 주세요.')
  expect(view.text()).toContain('더 보기로 이어 받은 종목은 변경 전후 잔고가 섞일 수 있습니다.')
  vi.mocked(account.getBalance).mockResolvedValueOnce({ ...balancePage, hasMore: false, nextCursor: null })
  await view.get('[data-testid="load-more"]').trigger('click')
  await flushPromises()
  expect(account.getBalance).toHaveBeenLastCalledWith('a+b/==', expect.any(AbortSignal))
  expect(view.text()).not.toContain('변경 전후 잔고가 섞일 수 있습니다.')
})
