export interface BalanceSummary {
  totalPurchaseAmount: number | null
  totalEvaluationAmount: number | null
  totalEvaluationProfitLoss: number | null
  totalProfitRatePercent: number | null
}

export interface Holding {
  stockCode: string | null
  stockName: string | null
  holdingQuantity: number | null
  availableOrderQuantity: number | null
  purchasePrice: number | null
  currentPrice: number | null
  purchaseAmount: number | null
  evaluationAmount: number | null
  evaluationProfitLoss: number | null
  profitRatePercent: number | null
}

export interface BalancePage {
  summary: BalanceSummary
  holdings: Holding[]
  hasMore: boolean
  nextCursor: string | null
  queriedAt: string
}

export interface Deposit {
  depositAmount: number | null
  availableOrderAmount: number | null
  estimatedDepositD1: number | null
  estimatedDepositD2: number | null
  queriedAt: string
}
