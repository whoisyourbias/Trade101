export type OrderSide = 'BUY' | 'SELL'

export type PlaceOrderRequest = {
  stockCode: string
  quantity: number
} & (
  | { orderType: 'LIMIT'; price: number }
  | { orderType: 'MARKET'; price?: never }
)

export type OrderAcceptedResponse = {
  status: 'ACCEPTED'
  orderNumber: string
}

export type OrderHistorySide = OrderSide | 'UNKNOWN' | null

export interface UnfilledOrderItem {
  orderNumber: string | null
  originalOrderNumber: string | null
  stockCode: string | null
  stockName: string | null
  side: OrderHistorySide
  orderCategory: string | null
  orderTypeLabel: string | null
  orderStatusLabel: string | null
  orderQuantity: number | null
  orderPrice: number | null
  remainingQuantity: number | null
  cumulativeFilledAmount: number | null
  orderedTime: string | null
}

export interface OrderExecutionItem {
  orderNumber: string | null
  originalOrderNumber: string | null
  stockCode: string | null
  stockName: string | null
  side: OrderHistorySide
  orderCategory: string | null
  orderTypeLabel: string | null
  orderStatusLabel: string | null
  orderQuantity: number | null
  orderPrice: number | null
  remainingQuantity: number | null
  filledPrice: number | null
  filledQuantity: number | null
  orderedTime: string | null
}

export interface OrderPage<T> {
  items: T[]
  hasMore: boolean
  nextCursor: string | null
}

export type OrderSideFilter = 'ALL' | OrderSide

export interface OrderHistoryFilter {
  stockCode: string
  side: OrderSideFilter
}

export interface AmendOrderRequest {
  stockCode: string
  quantity: number
  price: number
}

export interface CancelOrderRequest {
  stockCode: string
  quantity: number
}

export type OrderUpdateStatus = 'RECEIVED' | 'CONFIRMED' | 'EXECUTED' | 'CANCELLED' | 'REJECTED' | 'UNKNOWN'

export interface OrderUpdate {
  orderNumber: string
  stockCode: string | null
  status: OrderUpdateStatus
  cumulativeFilledQuantity: number | null
  remainingQuantity: number | null
  observedAt: string
}
