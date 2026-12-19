export interface PopularStock {
  stockCode: string
  stockName: string
  rank: number
  referencePrice: number | null
  baseChangeRatePercent: number | null
  previousBaseChangeRatePercent: number | null
  referenceAt: string | null
  currentPrice: number | null
  changeAmount: number | null
  changeRatePercent: number | null
  quoteCheckedAt: string | null
  quoteStatus: 'PENDING' | 'AVAILABLE' | 'PARTIAL' | 'MISSING' | 'STALE' | 'UNAVAILABLE'
}

export interface PopularStockSnapshot {
  items: PopularStock[]
  rankedAt: string
  rankingStatus: 'FRESH' | 'STALE'
}

export type Trade = Pick<
  PopularStock,
  'stockCode' | 'currentPrice' | 'changeAmount' | 'changeRatePercent'
> & {
  observedAt: string
}

export interface StockSearchItem {
  stockCode: string
  stockName: string
  market: 'KOSPI' | 'KOSDAQ'
}

export interface StockSearchResult {
  items: StockSearchItem[]
}
