import type { Session } from '@/types/auth'
import type { OrderExecutionItem, OrderPage, UnfilledOrderItem } from '@/types/order'

export const connected: Session = {
  authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED',
}

export const unfilledItem: UnfilledOrderItem = {
  orderNumber: '0000140', originalOrderNumber: null, stockCode: '005930', stockName: '삼성전자',
  side: 'BUY', orderCategory: '매수', orderTypeLabel: '보통', orderStatusLabel: '접수',
  orderQuantity: 3, orderPrice: 70000, remainingQuantity: 2, cumulativeFilledAmount: null, orderedTime: '090001',
}

export const executionItem: OrderExecutionItem = {
  orderNumber: '0000150', originalOrderNumber: null, stockCode: '000660', stockName: 'SK하이닉스',
  side: 'SELL', orderCategory: '매도', orderTypeLabel: '보통', orderStatusLabel: '체결',
  orderQuantity: 2, orderPrice: 182000, remainingQuantity: 0, filledPrice: 182000, filledQuantity: 2,
  orderedTime: '090500',
}

export function orderPage<T>(items: T[], overrides: Partial<OrderPage<T>> = {}): OrderPage<T> {
  return { items, hasMore: false, nextCursor: null, ...overrides }
}

export function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason: unknown) => void
  const promise = new Promise<T>((accept, fail) => {
    resolve = accept
    reject = fail
  })
  return { promise, resolve, reject }
}
