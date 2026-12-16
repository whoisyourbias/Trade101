export type Interval = 'SECOND' | 'MINUTE' | 'HOUR' | 'DAY' | 'WEEK' | 'MONTH'
export type ChartMode = 'candles' | 'line'
export const periods: Record<Interval, readonly number[]> = {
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
export type DetailEnvelope = Selection & { syncVersion: number; traceId?: string }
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

export type IndicatorKind = 'MA' | 'BOLLINGER' | 'RSI' | 'MACD'
export type IndicatorPlacement = 'PRICE' | 'PANEL'
export type MaPeriod = 5 | 20 | 60 | 120
export type IndicatorSettings = {
  version: 1
  ma: Record<MaPeriod, boolean>
  bollinger: boolean
  rsi: boolean
  macd: boolean
}
export type HistoryPurpose = 'DISPLAY' | 'CONTEXT'
export type MaPoint = { value: number | null }
export type BollingerPoint = { upper: number | null; middle: number | null; lower: number | null }
export type RsiPoint = { value: number | null }
export type MacdPoint = { macd: number | null; signal: number | null; histogram: number | null }
