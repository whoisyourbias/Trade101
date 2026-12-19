import { defineStore } from 'pinia'
import { reactive, ref, watch } from 'vue'
import type { EventSourceMessage } from 'eventsource-parser'
import { useMemberSseStore } from '@/stores/memberSse'
import type { OrderUpdate, OrderUpdateStatus } from '@/types/order'

export type SequencedOrderUpdate = OrderUpdate & { sequence: number }

const statuses: readonly OrderUpdateStatus[] = ['RECEIVED', 'CONFIRMED', 'EXECUTED', 'CANCELLED', 'REJECTED', 'UNKNOWN']

export const orderStatusLabels: Record<OrderUpdateStatus, string> = {
  RECEIVED: '접수', CONFIRMED: '확인', EXECUTED: '체결', CANCELLED: '취소', REJECTED: '거부', UNKNOWN: '알 수 없음',
}

function quantity(value: unknown) {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0 ? value : undefined
}

function parseOrderUpdate(data: string): OrderUpdate | undefined {
  let payload: unknown
  try {
    payload = JSON.parse(data)
  } catch {
    return undefined
  }
  if (!payload || typeof payload !== 'object') return undefined
  const value = payload as Record<string, unknown>
  const cumulativeFilledQuantity = value.cumulativeFilledQuantity === null ? null : quantity(value.cumulativeFilledQuantity)
  const remainingQuantity = value.remainingQuantity === null ? null : quantity(value.remainingQuantity)
  if (typeof value.orderNumber !== 'string' || value.orderNumber === ''
    || !statuses.includes(value.status as OrderUpdateStatus)
    || cumulativeFilledQuantity === undefined || remainingQuantity === undefined
    || typeof value.observedAt !== 'string'
    || (value.stockCode !== null && value.stockCode !== undefined && typeof value.stockCode !== 'string')) {
    return undefined
  }
  return {
    orderNumber: value.orderNumber,
    stockCode: typeof value.stockCode === 'string' ? value.stockCode : null,
    status: value.status as OrderUpdateStatus,
    cumulativeFilledQuantity,
    remainingQuantity,
    observedAt: value.observedAt,
  }
}

function isBrowserInterrupted(status: string | undefined) {
  return status === 'interrupted' || status === 'occupied' || status === 'denied'
}

export const useOrderStore = defineStore('order', () => {
  const sse = useMemberSseStore()
  const updates = reactive(new Map<string, SequencedOrderUpdate>())
  const sequence = ref(0)
  const resyncVersion = ref(0)
  const executionVersion = ref(0)
  let holders = 0
  let releaseStream: (() => void) | undefined

  function receive(message: EventSourceMessage) {
    if (message.event !== 'order-update') return
    const update = parseOrderUpdate(message.data)
    if (!update) return
    sequence.value++
    // 주문번호는 앞자리 0까지 같은 문자열일 때만 같은 주문이다.
    const previous = updates.get(update.orderNumber)
    // null은 값 없음이므로 앞서 받은 수량을 지우지 않는다. 지우면 끝난 주문이 처음 조회한 잔량으로 돌아간다.
    updates.set(update.orderNumber, {
      ...update,
      stockCode: update.stockCode ?? previous?.stockCode ?? null,
      cumulativeFilledQuantity: update.cumulativeFilledQuantity ?? previous?.cumulativeFilledQuantity ?? null,
      remainingQuantity: update.remainingQuantity ?? previous?.remainingQuantity ?? null,
      sequence: sequence.value,
    })
    if (update.status === 'EXECUTED') executionVersion.value++
  }

  function latest(orderNumber: string | null, after = 0) {
    if (orderNumber === null) return undefined
    const update = updates.get(orderNumber)
    return update && update.sequence > after ? update : undefined
  }

  function acquire() {
    holders++
    if (holders === 1) releaseStream = sse.listen(receive)
    let released = false
    return () => {
      if (released) return
      released = true
      holders--
      if (holders === 0) {
        releaseStream?.()
        releaseStream = undefined
        updates.clear()
      }
    }
  }

  watch(() => sse.status, (status, previous) => {
    if (holders > 0 && status === 'ready' && isBrowserInterrupted(previous)) resyncVersion.value++
  }, { flush: 'sync' })
  watch(() => sse.upstreamRecovering, (recovering, previous) => {
    if (holders > 0 && !recovering && previous) resyncVersion.value++
  }, { flush: 'sync' })

  return { updates, sequence, resyncVersion, executionVersion, latest, acquire }
})
