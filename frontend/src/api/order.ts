import { protectedChange } from './auth'
import { ApiError } from './errors'
import type { OrderAcceptedResponse, OrderSide, PlaceOrderRequest } from '@/types/order'

export const unknownOrderMessage = '주문 결과를 확인하지 못했습니다. 주문이 접수되었을 수 있으니 주문 내역을 확인해 주세요.'

export async function placeOrder(
  side: OrderSide,
  request: PlaceOrderRequest,
  idempotencyKey: string,
  onSend: () => void,
): Promise<OrderAcceptedResponse> {
  const result = await protectedChange<OrderAcceptedResponse>(
    'post',
    side === 'BUY' ? '/me/orders/buy' : '/me/orders/sell',
    request,
    { timeout: 10_000, headers: { 'Idempotency-Key': idempotencyKey }, onSend, expectedStatus: 200 },
  )
  if (result?.status !== 'ACCEPTED' || typeof result.orderNumber !== 'string' || (result.orderNumber.length === 0 || /[^0-9]/.test(result.orderNumber))) {
    throw new ApiError('ORDER_RESULT_UNKNOWN', unknownOrderMessage)
  }
  return result
}
