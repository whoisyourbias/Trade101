export type Interval = 'LIVE' | 'SECOND' | 'MINUTE' | 'HOUR' | 'DAY' | 'WEEK' | 'MONTH'
export type ChartMode = 'candles' | 'line'
export const periods: Record<Interval, readonly number[]> = {
  LIVE: [],
  SECOND: [],
  MINUTE: [],
  HOUR: [],
  DAY: [1, 3, 6],
  WEEK: [3, 6, 12],
  MONTH: [3, 6, 12],
}

export type ChartDates = { startDate: string; endDate: string }
export type StockChoice = { stockCode: string; interval: Interval; rangeMonths: number } & Partial<ChartDates>
export type Selection = StockChoice & { streamEpoch: string; selectionVersion: number }
export type DetailEnvelope = Selection & { syncVersion: number }
export type Quote = {
  kind?: 'SNAPSHOT' | 'UPDATE'
  stockName: string | null
  currentPrice: number | null
  changeAmount: number | null
  changeRatePercent: number | null
  observedAt: string
}
export type Bar = {
  time?: string | null
  startDate: string
  endDate: string
  open: number
  high: number
  low: number
  close: number
  volume: number
  status: 'IN_PROGRESS' | 'FINAL' | 'UNKNOWN'
}
export type AreaState = 'LOADING' | 'READY' | 'EMPTY' | 'NOT_FOUND' | 'TEMPORARY_FAILURE' | 'INTERRUPTED' | 'ACCESS_LOST'
export type Snapshot = { snapshotId: string; chartRevision: number; partCount: number }
