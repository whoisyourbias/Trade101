export interface PopularStock {
  stockCode: string
  stockName: string
  rank: number
  referencePrice: number | null
  baseChangeRatePercent: number | null
  previousBaseChangeRatePercent: number | null
  referenceAt: string | null
}

export interface PopularStockSnapshot {
  items: PopularStock[]
  rankedAt: string
  rankingStatus: 'FRESH' | 'STALE'
}
