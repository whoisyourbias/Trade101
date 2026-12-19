import { flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { effectScope } from 'vue'
import * as authApi from '@/api/auth'
import { ApiError } from '@/api/errors'
import * as orderApi from '@/api/order'
import { useAuthStore } from '@/stores/auth'
import { useMemberSseStore } from '@/stores/memberSse'
import type { OrderExecutionItem, OrderPage, UnfilledOrderItem } from '@/types/order'
import { useOrderHistory } from '../useOrderHistory'
import { connected, deferred, executionItem, orderPage, unfilledItem } from './fixtures'

vi.mock('@/api/order', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/order')>(),
  getUnfilledOrders: vi.fn<typeof orderApi.getUnfilledOrders>(),
  getOrderExecutions: vi.fn<typeof orderApi.getOrderExecutions>(),
}))
vi.mock('@/api/auth')
const stream = vi.hoisted(() => ({ emit: undefined as undefined | ((message: { event: string; data: string }) => void) }))
vi.mock('@/api/memberSse', () => ({
  readMemberStream: (_: AbortSignal, onMessage: (message: { event: string; data: string }) => void) => {
    stream.emit = onMessage
    return new Promise<void>(() => {})
  },
}))

function orderUpdate(orderNumber: string, overrides: Record<string, unknown> = {}) {
  stream.emit!({
    event: 'order-update',
    data: JSON.stringify({
      orderNumber, stockCode: '005930', status: 'EXECUTED', cumulativeFilledQuantity: 1,
      remainingQuantity: 1, observedAt: '2026-12-18T01:00:00Z', ...overrides,
    }),
  })
}

const unfilled = vi.mocked(orderApi.getUnfilledOrders)
const executions = vi.mocked(orderApi.getOrderExecutions)
let scope: ReturnType<typeof effectScope>

function setup() {
  scope = effectScope()
  const history = scope.run(() => useOrderHistory())!
  history.start()
  return history
}

const second: UnfilledOrderItem = { ...unfilledItem, orderNumber: '0000141' }
const third: UnfilledOrderItem = { ...unfilledItem, orderNumber: '0000142' }

beforeEach(() => {
  setActivePinia(createPinia())
  useAuthStore().session = connected
  unfilled.mockReset()
  executions.mockReset()
})

afterEach(() => {
  scope?.stop()
})

describe('첫 페이지와 필터', () => {
  it('시작하면 미체결 첫 페이지를 기본 필터로 조회한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const history = setup()
    expect(history.unfilled.status).toBe('loading')
    await flushPromises()

    expect(unfilled).toHaveBeenCalledTimes(1)
    expect(unfilled.mock.calls[0]!.slice(0, 2)).toEqual([{ stockCode: '', side: 'ALL' }, undefined])
    expect(unfilled.mock.calls[0]![2]).toBeInstanceOf(AbortSignal)
    expect(history.unfilled.status).toBe('ready')
    expect(history.unfilledRows.value.map(row => row.orderNumber)).toEqual(['0000140'])
    expect(executions).not.toHaveBeenCalled()
  })

  it('필터를 적용하면 기존 페이지를 버리고 대문자로 바꾼 필터로 첫 페이지를 다시 조회한다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    const history = setup()
    await flushPromises()
    const next = deferred<OrderPage<UnfilledOrderItem>>()
    unfilled.mockReturnValueOnce(next.promise)

    history.draft.stockCode = '0001a0'
    history.draft.side = 'SELL'
    history.applyFilter()

    expect(history.unfilled.status).toBe('loading')
    expect(history.unfilledRows.value).toEqual([])
    expect(unfilled.mock.calls[1]!.slice(0, 2)).toEqual([{ stockCode: '0001A0', side: 'SELL' }, undefined])
    next.resolve(orderPage([second]))
    await flushPromises()
    expect(history.unfilledRows.value.map(row => row.orderNumber)).toEqual(['0000141'])
    expect(history.draft.stockCode).toBe('0001A0')
  })

  it.each(['abc', '00593', '0059300', '0001-0'])('잘못된 종목코드 %s 이면 요청하지 않고 안내한다', async (code) => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const history = setup()
    await flushPromises()

    history.draft.stockCode = code
    history.applyFilter()

    expect(unfilled).toHaveBeenCalledTimes(1)
    expect(history.filterError.value).not.toBe('')
    expect(history.filter.stockCode).toBe('')
    expect(history.unfilledRows.value).toHaveLength(1)
  })

  it('탭을 전환할 때마다 그 탭을 현재 필터로 첫 페이지부터 조회한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    executions.mockResolvedValue(orderPage([executionItem]))
    const history = setup()
    await flushPromises()
    unfilled.mockResolvedValueOnce(orderPage([second]))
    history.loadMore()
    await flushPromises()
    expect(history.unfilledRows.value).toHaveLength(2)

    history.draft.side = 'BUY'
    history.applyFilter()
    await flushPromises()
    history.selectTab('executions')
    await flushPromises()
    expect(executions).toHaveBeenLastCalledWith({ stockCode: '', side: 'BUY' }, undefined, expect.any(AbortSignal))
    expect(history.executionRows.value.map(row => row.orderNumber)).toEqual(['0000150'])

    history.selectTab('unfilled')
    expect(history.unfilled.status).toBe('loading')
    expect(history.unfilledRows.value).toEqual([])
    await flushPromises()
    expect(unfilled).toHaveBeenLastCalledWith({ stockCode: '', side: 'BUY' }, undefined, expect.any(AbortSignal))
    expect(history.unfilledRows.value).toHaveLength(1)
  })

  it('같은 탭을 다시 선택하면 조회하지 않는다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const history = setup()
    await flushPromises()
    history.selectTab('unfilled')
    expect(unfilled).toHaveBeenCalledTimes(1)
  })
})

describe('더 보기', () => {
  it('다음 페이지가 있을 때만 이어 받아 뒤에 붙이고 마지막 페이지에서 멈춘다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    unfilled.mockResolvedValueOnce(orderPage([second], { hasMore: false, nextCursor: null }))
    const history = setup()
    await flushPromises()
    expect(history.canLoadMore.value).toBe(true)

    history.loadMore()
    expect(history.unfilled.status).toBe('loading-more')
    await flushPromises()

    expect(unfilled.mock.calls[1]!.slice(0, 2)).toEqual([{ stockCode: '', side: 'ALL' }, 'c1'])
    expect(history.unfilledRows.value.map(row => row.orderNumber)).toEqual(['0000140', '0000141'])
    expect(history.canLoadMore.value).toBe(false)
    history.loadMore()
    expect(unfilled).toHaveBeenCalledTimes(2)
  })

  it('hasMore가 true여도 nextCursor가 없으면 더 보기를 할 수 없다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem], { hasMore: true, nextCursor: null }))
    const history = setup()
    await flushPromises()
    expect(history.canLoadMore.value).toBe(false)
    history.loadMore()
    expect(unfilled).toHaveBeenCalledTimes(1)
  })

  it('더 보기가 실패하면 기존 행을 유지하고 같은 페이지를 다시 요청할 수 있다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    unfilled.mockRejectedValueOnce(new ApiError('KIWOOM_RATE_LIMIT', '호출 한도', 429))
    unfilled.mockResolvedValueOnce(orderPage([second]))
    const history = setup()
    await flushPromises()

    history.loadMore()
    await flushPromises()
    expect(history.unfilled.status).toBe('error')
    expect(history.unfilled.failedRequest).toBe('more')
    expect(history.unfilled.error?.message).toBe('호출 한도')
    expect(history.unfilledRows.value).toHaveLength(1)
    expect(history.canLoadMore.value).toBe(true)

    history.loadMore()
    await flushPromises()
    expect(unfilled.mock.calls[2]![1]).toBe('c1')
    expect(history.unfilledRows.value).toHaveLength(2)
    expect(history.unfilled.error).toBeNull()
  })
})

describe('재조회', () => {
  it('재조회 중에는 기존 행을 유지하고 성공하면 첫 페이지로 교체한다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    unfilled.mockResolvedValueOnce(orderPage([second]))
    const history = setup()
    await flushPromises()
    history.loadMore()
    await flushPromises()
    const refreshed = deferred<OrderPage<UnfilledOrderItem>>()
    unfilled.mockReturnValueOnce(refreshed.promise)

    history.refreshVisible()
    expect(history.unfilled.status).toBe('refreshing')
    expect(history.unfilledRows.value).toHaveLength(2)
    expect(unfilled.mock.calls[2]![1]).toBeUndefined()

    refreshed.resolve(orderPage([third]))
    await flushPromises()
    expect(history.unfilled.status).toBe('ready')
    expect(history.unfilledRows.value.map(row => row.orderNumber)).toEqual(['0000142'])
  })

  it('재조회가 실패하면 기존 행과 실패 안내를 함께 두고 다시 조회로 복구한다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    unfilled.mockRejectedValueOnce(new ApiError('KIWOOM_UPSTREAM_ERROR', '외부 조회 실패', 502))
    unfilled.mockResolvedValueOnce(orderPage([second]))
    const history = setup()
    await flushPromises()

    history.refreshVisible()
    await flushPromises()
    expect(history.unfilled.status).toBe('error')
    expect(history.unfilled.failedRequest).toBe('first')
    expect(history.unfilled.error?.message).toBe('외부 조회 실패')
    expect(history.unfilledRows.value.map(row => row.orderNumber)).toEqual(['0000140'])
    expect(history.canLoadMore.value).toBe(false)

    history.retry()
    expect(history.unfilled.status).toBe('refreshing')
    await flushPromises()
    expect(history.unfilledRows.value.map(row => row.orderNumber)).toEqual(['0000141'])
    expect(history.unfilled.error).toBeNull()
  })

  it('첫 조회가 실패하면 행 없이 실패 상태가 되고 다시 조회할 수 있다', async () => {
    unfilled.mockRejectedValueOnce(new ApiError('KIWOOM_RATE_LIMIT', '호출 한도', 429))
    unfilled.mockResolvedValueOnce(orderPage([]))
    const history = setup()
    await flushPromises()
    expect(history.unfilled.status).toBe('error')
    expect(history.unfilledRows.value).toEqual([])

    history.retry()
    expect(history.unfilled.status).toBe('loading')
    await flushPromises()
    expect(history.unfilled.status).toBe('ready')
  })

  it('늦게 도착한 이전 세대 응답은 무시하고 이전 요청을 취소한다', async () => {
    const stale = deferred<OrderPage<UnfilledOrderItem>>()
    const latest = deferred<OrderPage<UnfilledOrderItem>>()
    unfilled.mockReturnValueOnce(stale.promise).mockReturnValueOnce(latest.promise)
    const history = setup()
    const firstSignal = unfilled.mock.calls[0]![2]!

    history.draft.side = 'SELL'
    history.applyFilter()
    expect(firstSignal.aborted).toBe(true)

    latest.resolve(orderPage([second]))
    await flushPromises()
    stale.resolve(orderPage([unfilledItem]))
    await flushPromises()
    expect(history.unfilledRows.value.map(row => row.orderNumber)).toEqual(['0000141'])
  })

  it('더 보기 중 탭을 옮기면 늦게 온 이전 탭 결과를 붙이지 않는다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    const more = deferred<OrderPage<UnfilledOrderItem>>()
    unfilled.mockReturnValueOnce(more.promise)
    executions.mockResolvedValue(orderPage<OrderExecutionItem>([]))
    const history = setup()
    await flushPromises()

    history.loadMore()
    history.selectTab('executions')
    more.resolve(orderPage([second]))
    await flushPromises()

    expect(history.unfilled.pages).toEqual([])
    expect(history.unfilled.status).toBe('idle')
  })
})

describe('실시간 반영', () => {
  it('같은 주문번호 행만 상태·체결·잔량을 덧씌우고 다른 행은 그대로 둔다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem, { ...unfilledItem, orderNumber: '140' }]))
    const history = setup()
    await flushPromises()

    orderUpdate('0000140', { cumulativeFilledQuantity: 1, remainingQuantity: 1 })

    const [target, other] = history.unfilledRows.value
    expect(target).toMatchObject({ orderStatusLabel: '체결', liveFilledQuantity: 1, remainingQuantity: 1, changeBlocked: false })
    expect(other).toMatchObject({ orderStatusLabel: '접수', liveFilledQuantity: null, remainingQuantity: 2 })
  })

  it('재조회 요청 전에 받은 이벤트는 새 결과에 덧씌우지 않고 이후 이벤트만 덧씌운다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem]))
    const history = setup()
    await flushPromises()
    orderUpdate('0000140', { status: 'CONFIRMED', cumulativeFilledQuantity: 0, remainingQuantity: 2 })
    const refreshed = deferred<OrderPage<UnfilledOrderItem>>()
    unfilled.mockReturnValueOnce(refreshed.promise)

    history.refreshVisible()
    refreshed.resolve(orderPage([{ ...unfilledItem, orderStatusLabel: '체결', remainingQuantity: 1 }]))
    await flushPromises()
    expect(history.unfilledRows.value[0]).toMatchObject({ orderStatusLabel: '체결', remainingQuantity: 1, liveFilledQuantity: null })

    orderUpdate('0000140', { cumulativeFilledQuantity: 2, remainingQuantity: 0, status: 'EXECUTED' })
    expect(history.unfilledRows.value[0]).toMatchObject({ remainingQuantity: 0, liveFilledQuantity: 2 })
  })

  it('잔량 0 이벤트면 행을 남기고 동작을 막는다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const history = setup()
    await flushPromises()

    orderUpdate('0000140', { status: 'CANCELLED', cumulativeFilledQuantity: 0, remainingQuantity: 0 })

    expect(history.unfilledRows.value).toHaveLength(1)
    expect(history.unfilledRows.value[0]).toMatchObject({ orderStatusLabel: '취소', remainingQuantity: 0, changeBlocked: true })
  })

  it('잔량이 없는 이벤트가 와도 잔량 0으로 막힌 행을 되살리지 않는다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const history = setup()
    await flushPromises()

    orderUpdate('0000140', { cumulativeFilledQuantity: 2, remainingQuantity: 0 })
    orderUpdate('0000140', { status: 'UNKNOWN', cumulativeFilledQuantity: null, remainingQuantity: null })

    expect(history.unfilledRows.value[0]).toMatchObject({ remainingQuantity: 0, liveFilledQuantity: 2, changeBlocked: true })
  })

  it('재조회 중에는 이미 받은 이벤트를 계속 덧씌운다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem]))
    const history = setup()
    await flushPromises()
    orderUpdate('0000140', { cumulativeFilledQuantity: 2, remainingQuantity: 0 })
    unfilled.mockReturnValueOnce(deferred<OrderPage<UnfilledOrderItem>>().promise)

    history.refreshVisible()

    expect(history.unfilled.status).toBe('refreshing')
    expect(history.unfilledRows.value[0]).toMatchObject({ remainingQuantity: 0, liveFilledQuantity: 2, changeBlocked: true })
  })

  it('재조회가 실패해도 이미 받은 이벤트를 계속 덧씌운다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem]))
    unfilled.mockRejectedValueOnce(new ApiError('KIWOOM_UPSTREAM_ERROR', '외부 조회 실패', 502))
    const history = setup()
    await flushPromises()
    orderUpdate('0000140', { cumulativeFilledQuantity: 2, remainingQuantity: 0 })

    history.refreshVisible()
    await flushPromises()

    expect(history.unfilled.status).toBe('error')
    expect(history.unfilledRows.value[0]).toMatchObject({ remainingQuantity: 0, liveFilledQuantity: 2, changeBlocked: true })
  })

  it('회원 실시간 연결이 복구되면 보이는 탭만 기존 행을 유지한 채 재조회한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    setup()
    await flushPromises()
    const sse = useMemberSseStore()

    sse.status = 'interrupted'
    sse.status = 'ready'
    await flushPromises()

    expect(unfilled).toHaveBeenCalledTimes(2)
    expect(unfilled.mock.calls[1]![1]).toBeUndefined()
    expect(executions).not.toHaveBeenCalled()
  })

  it('키움 복구가 끝나면 보이는 탭을 refreshing으로 재조회한다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem]))
    const pending = deferred<OrderPage<UnfilledOrderItem>>()
    unfilled.mockReturnValueOnce(pending.promise)
    const history = setup()
    await flushPromises()
    const sse = useMemberSseStore()

    sse.upstreamRecovering = true
    sse.upstreamRecovering = false
    await flushPromises()

    expect(history.unfilled.status).toBe('refreshing')
    expect(history.unfilledRows.value).toHaveLength(1)
    pending.resolve(orderPage([]))
    await flushPromises()
  })

  describe('체결 탭 묶음 재조회', () => {
    beforeEach(() => {
      vi.useFakeTimers()
    })

    afterEach(() => {
      vi.useRealTimers()
    })

    it('체결 탭이 보이는 동안 체결 이벤트를 3초 동안 모아 한 번만 재조회한다', async () => {
      unfilled.mockResolvedValue(orderPage([]))
      executions.mockResolvedValue(orderPage([executionItem]))
      const history = setup()
      history.selectTab('executions')
      await flushPromises()
      expect(executions).toHaveBeenCalledTimes(1)

      orderUpdate('0000150')
      await vi.advanceTimersByTimeAsync(1000)
      orderUpdate('0000151')
      orderUpdate('0000152', { status: 'CONFIRMED' })
      await vi.advanceTimersByTimeAsync(1999)
      expect(executions).toHaveBeenCalledTimes(1)

      await vi.advanceTimersByTimeAsync(1)
      expect(executions).toHaveBeenCalledTimes(2)
      expect(executions).toHaveBeenLastCalledWith({ stockCode: '', side: 'ALL' }, undefined, expect.any(AbortSignal))
      expect(history.executionRows.value).toHaveLength(1)

      orderUpdate('0000153')
      await vi.advanceTimersByTimeAsync(3000)
      expect(executions).toHaveBeenCalledTimes(3)
    })

    it('체결 탭이 숨어 있으면 체결 이벤트로 재조회하지 않는다', async () => {
      unfilled.mockResolvedValue(orderPage([unfilledItem]))
      setup()
      await flushPromises()

      orderUpdate('0000150')
      await vi.advanceTimersByTimeAsync(5000)

      expect(executions).not.toHaveBeenCalled()
      expect(unfilled).toHaveBeenCalledTimes(1)
    })

    it('타이머 중 체결 탭을 떠나면 재조회하지 않는다', async () => {
      unfilled.mockResolvedValue(orderPage([]))
      executions.mockResolvedValue(orderPage([executionItem]))
      const history = setup()
      history.selectTab('executions')
      await flushPromises()

      orderUpdate('0000150')
      history.selectTab('unfilled')
      await vi.advanceTimersByTimeAsync(5000)

      expect(executions).toHaveBeenCalledTimes(1)
      expect(unfilled).toHaveBeenCalledTimes(2)
    })
  })
})

describe('접근 오류', () => {
  it.each([
    new ApiError('AUTH_REQUIRED', '로그인 필요', 401),
    new ApiError('KIWOOM_CONNECTION_REQUIRED', '연결 필요', 403),
  ])('$code 이면 목록을 비우고 로그인 상태를 다시 확인한다', async (error) => {
    unfilled.mockRejectedValueOnce(error)
    vi.mocked(authApi.getSession).mockResolvedValue({ authenticated: false, memberId: null, kiwoomConnectionStatus: null })
    const history = setup()
    await flushPromises()

    expect(history.accessRecovery.value).toBe(true)
    expect(history.unfilled.status).toBe('idle')
    expect(history.unfilled.error).toBeNull()
    expect(authApi.getSession).toHaveBeenCalled()
    expect(useAuthStore().session.authenticated).toBe(false)
  })
})
