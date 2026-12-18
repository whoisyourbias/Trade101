import type { BalancePage, Deposit, Holding } from '@/types/account'
import type { Session } from '@/types/auth'

export const connected: Session = {
  authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED',
}
export const balancePage: BalancePage = {
  summary: {
    totalPurchaseAmount: null, totalEvaluationAmount: 2000000,
    totalEvaluationProfitLoss: 0, totalProfitRatePercent: -2.35,
  },
  holdings: [], hasMore: true, nextCursor: 'a+b/==', queriedAt: '2026-12-13T00:00:00Z',
}
export const holding: Holding = {
  stockCode: '005930', stockName: '삼성전자', holdingQuantity: 10, availableOrderQuantity: 6,
  purchasePrice: 70000, currentPrice: null, purchaseAmount: 700000, evaluationAmount: 650000,
  evaluationProfitLoss: -50000, profitRatePercent: -7.14,
}
export const unnamedHolding: Holding = { ...holding, stockName: null, stockCode: '000660' }
export const codelessHolding: Holding = { ...holding, stockName: '코드 없음', stockCode: null }
export const malformedHolding: Holding = { ...holding, stockName: '형식 오류', stockCode: '12-34' }
export const gainHolding: Holding = {
  stockCode: '000660', stockName: 'SK하이닉스', holdingQuantity: 3, availableOrderQuantity: 3,
  purchasePrice: 175500, currentPrice: 182000, purchaseAmount: 526500, evaluationAmount: 546000,
  evaluationProfitLoss: 19500, profitRatePercent: 3.7,
}
export const flatHolding: Holding = {
  ...gainHolding, stockCode: '035420', stockName: 'NAVER', currentPrice: 175500, evaluationAmount: 526500,
  evaluationProfitLoss: 0, profitRatePercent: 0,
}
export const emptyHolding: Holding = {
  stockCode: null, stockName: null, holdingQuantity: 7, availableOrderQuantity: null,
  purchasePrice: null, currentPrice: null, purchaseAmount: null, evaluationAmount: null,
  evaluationProfitLoss: null, profitRatePercent: null,
}

export function holdingsPage(holdings: Holding[], overrides: Partial<BalancePage> = {}): BalancePage {
  return { ...balancePage, holdings, hasMore: false, nextCursor: null, ...overrides }
}

export const deposit: Deposit = {
  depositAmount: 1000000, availableOrderAmount: 850000,
  estimatedDepositD1: null, estimatedDepositD2: null, queriedAt: '2026-12-13T00:01:00Z',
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
