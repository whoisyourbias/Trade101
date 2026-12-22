import type { ActionType, Answer, AnswerSpec, AppliedAction, OrderAction, OrderType, ScenarioStock } from '@/types/tutor'

const integer = new Intl.NumberFormat('ko-KR')
const decimal = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 4 })

export function formatWon(value: number): string {
  return `${integer.format(value)}원`
}

/** 손익처럼 방향이 있는 금액은 부호를 붙인다. */
export function formatSignedWon(value: number): string {
  return `${value > 0 ? '+' : ''}${integer.format(value)}원`
}

export function formatShares(value: number): string {
  return `${integer.format(value)}주`
}

/** 서버가 준 비율 값의 자릿수를 그대로 둔다. */
export function formatPercent(value: number, signed = false): string {
  return `${signed && value > 0 ? '+' : ''}${decimal.format(value)}%`
}

export const actionLabels: Record<ActionType, string> = { BUY: '매수', SELL: '매도', HOLD: '관망' }
export const orderTypeLabels: Record<OrderType, string> = { MARKET: '시장가', LIMIT: '지정가' }

/** 공개된 정답을 회원이 읽을 수 있는 문장으로 바꾼다. */
export function describeAnswer(answer: Answer, spec: AnswerSpec | null | undefined): string {
  if (answer.type === 'SELECT') return spec?.targets?.find((target) => target.id === answer.targetId)?.label ?? answer.targetId
  if (answer.type === 'CHOICE') return spec?.choices?.find((choice) => choice.id === answer.choiceId)?.text ?? answer.choiceId
  return `${decimal.format(answer.value)}${answer.unit}`
}

/** 회원이 낸 주문이나 서버가 적용한 모범 행동을 종목명이 들어간 문장으로 바꾼다. */
export function describeOrder(order: OrderAction | AppliedAction, stocks: readonly ScenarioStock[]): string {
  if (order.action === 'HOLD') return '관망'
  const parts = [actionLabels[order.action]]
  if (order.symbol) parts.unshift(stocks.find((stock) => stock.symbol === order.symbol)?.name ?? order.symbol)
  if (order.orderType) parts.push(orderTypeLabels[order.orderType])
  if (typeof order.limitPrice === 'number') parts.push(formatWon(order.limitPrice))
  if (typeof order.quantity === 'number') parts.push(formatShares(order.quantity))
  return parts.join(' ')
}
