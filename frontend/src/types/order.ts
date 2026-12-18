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
