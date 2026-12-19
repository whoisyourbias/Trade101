import { protectedChange } from './auth'
import { ApiError } from './errors'
import { http, unwrapResponse } from './http'
import type { ApiResponse } from '@/types/api'
import type {
  AmendOrderRequest, CancelOrderRequest, OrderAcceptedResponse, OrderExecutionItem, OrderHistoryFilter, OrderPage, OrderSide, PlaceOrderRequest,
  UnfilledOrderItem,
} from '@/types/order'

function historyParams(filter: OrderHistoryFilter, cursor?: string) {
  const params = new URLSearchParams()
  if (filter.stockCode !== '') params.set('stockCode', filter.stockCode)
  if (filter.side !== 'ALL') params.set('side', filter.side)
  if (cursor !== undefined) params.set('cursor', cursor)
  return params.toString() === '' ? undefined : params
}

async function getOrderPage<T>(path: string, filter: OrderHistoryFilter, cursor?: string, signal?: AbortSignal) {
  const { data } = await http.get<ApiResponse<OrderPage<T>>>(path, { params: historyParams(filter, cursor), signal })
  return unwrapResponse(data)
}

export function getUnfilledOrders(filter: OrderHistoryFilter, cursor?: string, signal?: AbortSignal) {
  return getOrderPage<UnfilledOrderItem>('/me/orders/unfilled', filter, cursor, signal)
}

export function getOrderExecutions(filter: OrderHistoryFilter, cursor?: string, signal?: AbortSignal) {
  return getOrderPage<OrderExecutionItem>('/me/orders/executions', filter, cursor, signal)
}

export const unknownOrderMessage = '주문 결과를 확인하지 못했습니다. 주문이 접수되었을 수 있으니 주문 내역을 확인해 주세요.'

async function submitOrderChange(path: string, body: object, idempotencyKey: string, onSend: () => void) {
  const result = await protectedChange<OrderAcceptedResponse>(
    'post',
    path,
    body,
    { timeout: 10_000, headers: { 'Idempotency-Key': idempotencyKey }, onSend, expectedStatus: 200 },
  )
  if (result?.status !== 'ACCEPTED' || typeof result.orderNumber !== 'string' || (result.orderNumber.length === 0 || /[^0-9]/.test(result.orderNumber))) {
    throw new ApiError('ORDER_RESULT_UNKNOWN', unknownOrderMessage)
  }
  return result
}

export function placeOrder(
  side: OrderSide,
  request: PlaceOrderRequest,
  idempotencyKey: string,
  onSend: () => void,
): Promise<OrderAcceptedResponse> {
  return submitOrderChange(side === 'BUY' ? '/me/orders/buy' : '/me/orders/sell', request, idempotencyKey, onSend)
}

export function amendOrder(
  targetOrderNumber: string,
  request: AmendOrderRequest,
  idempotencyKey: string,
  onSend: () => void,
): Promise<OrderAcceptedResponse> {
  return submitOrderChange(`/me/orders/${encodeURIComponent(targetOrderNumber)}/corrections`,
    request, idempotencyKey, onSend)
}

export function cancelOrder(
  targetOrderNumber: string,
  request: CancelOrderRequest,
  idempotencyKey: string,
  onSend: () => void,
): Promise<OrderAcceptedResponse> {
  return submitOrderChange(`/me/orders/${encodeURIComponent(targetOrderNumber)}/cancellations`,
    request, idempotencyKey, onSend)
}
