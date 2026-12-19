import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { reactive } from 'vue'
import type { EventSourceMessage } from 'eventsource-parser'
import { useOrderStore } from '../order'

type Listener = (message: EventSourceMessage) => void
type FakeSse = {
  status: 'idle' | 'connecting' | 'ready' | 'interrupted' | 'denied' | 'occupied'
  upstreamRecovering: boolean
  listeners: Set<Listener>
  listen: (listener: Listener) => () => void
}

const fake = vi.hoisted(() => ({ sse: undefined as unknown as FakeSse }))
vi.mock('@/stores/memberSse', () => ({ useMemberSseStore: () => fake.sse }))

function emit(data: unknown, event = 'order-update') {
  const message = { event, data: typeof data === 'string' ? data : JSON.stringify(data) }
  fake.sse.listeners.forEach(listener => listener(message))
}

function update(orderNumber: string, overrides: Record<string, unknown> = {}) {
  return {
    orderNumber, stockCode: '005930', status: 'EXECUTED', cumulativeFilledQuantity: 1,
    remainingQuantity: 1, observedAt: '2026-12-18T01:00:00Z', ...overrides,
  }
}

beforeEach(() => {
  setActivePinia(createPinia())
  const listeners = new Set<Listener>()
  fake.sse = reactive({
    status: 'ready',
    upstreamRecovering: false,
    listeners,
    listen(listener: Listener) {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
  }) as FakeSse
})

describe('order-update 수신', () => {
  it('주문번호 문자열 그대로 최신 이벤트를 저장하고 다른 주문은 바꾸지 않는다', () => {
    const store = useOrderStore()
    store.acquire()

    emit(update('0000140', { status: 'CONFIRMED', cumulativeFilledQuantity: 0, remainingQuantity: 2 }))
    emit(update('140', { status: 'CANCELLED', cumulativeFilledQuantity: null, remainingQuantity: 0 }))
    emit(update('0000140', { cumulativeFilledQuantity: 1, remainingQuantity: 1 }))

    expect(store.updates.get('0000140')).toMatchObject({ status: 'EXECUTED', cumulativeFilledQuantity: 1, remainingQuantity: 1, sequence: 3 })
    expect(store.updates.get('140')).toMatchObject({ status: 'CANCELLED', cumulativeFilledQuantity: null, sequence: 2 })
    expect(store.sequence).toBe(3)
  })

  it('값이 없는 필드는 같은 주문에서 마지막으로 받은 값을 유지한다', () => {
    const store = useOrderStore()
    store.acquire()

    emit(update('0000140', { status: 'CONFIRMED', cumulativeFilledQuantity: 0, remainingQuantity: 2 }))
    emit(update('0000140', { cumulativeFilledQuantity: 2, remainingQuantity: 0 }))
    emit(update('0000140', { status: 'UNKNOWN', stockCode: null, cumulativeFilledQuantity: null, remainingQuantity: null }))

    expect(store.updates.get('0000140')).toMatchObject({
      status: 'UNKNOWN', stockCode: '005930', cumulativeFilledQuantity: 2, remainingQuantity: 0, sequence: 3,
    })
  })

  it('이전 이벤트가 없으면 값이 없는 필드를 null로 둔다', () => {
    const store = useOrderStore()
    store.acquire()

    emit(update('0000140', { stockCode: null, cumulativeFilledQuantity: null, remainingQuantity: null }))

    expect(store.updates.get('0000140')).toMatchObject({ stockCode: null, cumulativeFilledQuantity: null, remainingQuantity: null })
  })

  it.each([
    'not json', 'null', '[]',
    JSON.stringify(update('')),
    JSON.stringify(update('0000140', { status: 'FILLED' })),
    JSON.stringify(update('0000140', { remainingQuantity: '1' })),
    JSON.stringify(update('0000140', { cumulativeFilledQuantity: -1 })),
    JSON.stringify(update('0000140', { observedAt: null })),
    JSON.stringify(update('0000140', { orderNumber: 140 })),
  ])('손상된 이벤트 %s 는 무시한다', (data) => {
    const store = useOrderStore()
    store.acquire()
    expect(() => emit(data)).not.toThrow()
    expect(store.updates.size).toBe(0)
    expect(store.sequence).toBe(0)
  })

  it('다른 이벤트는 무시한다', () => {
    const store = useOrderStore()
    store.acquire()
    emit(update('0000140'), 'holding-update')
    expect(store.updates.size).toBe(0)
  })

  it('EXECUTED 이벤트마다 executionVersion을 올린다', () => {
    const store = useOrderStore()
    store.acquire()
    emit(update('0000140'))
    emit(update('0000141', { status: 'CONFIRMED' }))
    emit(update('0000140', { remainingQuantity: 0 }))
    expect(store.executionVersion).toBe(2)
  })

  it('latest는 기준 순번 이후 이벤트만 돌려준다', () => {
    const store = useOrderStore()
    store.acquire()
    emit(update('0000140'))
    expect(store.latest('0000140', 0)?.sequence).toBe(1)
    expect(store.latest('0000140', 1)).toBeUndefined()
    expect(store.latest(null)).toBeUndefined()
  })
})

describe('재연결', () => {
  it.each(['interrupted', 'occupied', 'denied'] as const)('%s 에서 ready로 돌아오면 resyncVersion을 올린다', (status) => {
    const store = useOrderStore()
    store.acquire()
    fake.sse.status = status
    expect(store.resyncVersion).toBe(0)
    fake.sse.status = 'ready'
    expect(store.resyncVersion).toBe(1)
  })

  it('connecting에서 ready가 되는 첫 연결은 재조회 신호가 아니다', () => {
    fake.sse.status = 'connecting'
    const store = useOrderStore()
    store.acquire()
    fake.sse.status = 'ready'
    expect(store.resyncVersion).toBe(0)
  })

  it('키움 복구가 끝나면(true→false) resyncVersion을 올린다', () => {
    const store = useOrderStore()
    store.acquire()
    fake.sse.upstreamRecovering = true
    expect(store.resyncVersion).toBe(0)
    fake.sse.upstreamRecovering = false
    expect(store.resyncVersion).toBe(1)
  })
})

describe('구독 수명', () => {
  it('사용하는 화면이 모두 해제되면 구독을 해제하고 저장한 이벤트를 비운다', () => {
    const store = useOrderStore()
    const releaseFirst = store.acquire()
    const releaseSecond = store.acquire()
    expect(fake.sse.listeners.size).toBe(1)
    emit(update('0000140'))

    releaseFirst()
    releaseFirst()
    expect(fake.sse.listeners.size).toBe(1)
    releaseSecond()
    expect(fake.sse.listeners.size).toBe(0)
    expect(store.updates.size).toBe(0)
    expect(store.sequence).toBe(1)
  })
})
