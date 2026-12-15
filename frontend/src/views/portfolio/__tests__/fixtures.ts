import type { BalancePage, Deposit } from '@/types/account'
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
