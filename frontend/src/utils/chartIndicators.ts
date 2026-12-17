import type {
  BollingerPoint, IndicatorKind, IndicatorPlacement, IndicatorSettings, MaPeriod, MacdPoint, MaPoint, RsiPoint,
} from '@/types/stockDetail'

export const maPeriods: readonly MaPeriod[] = [5, 20, 60, 120]

type IndicatorDefinition = { kind: IndicatorKind; placement: IndicatorPlacement; label: string }

export const indicatorDefinitions: readonly IndicatorDefinition[] = [
  { kind: 'MA', placement: 'PRICE', label: '이동평균선' },
  { kind: 'BOLLINGER', placement: 'PRICE', label: '볼린저밴드(20, 2)' },
  { kind: 'RSI', placement: 'PANEL', label: 'RSI(14)' },
  { kind: 'MACD', placement: 'PANEL', label: 'MACD(12, 26, 9)' },
]

// 모든 지표가 표시 첫 봉부터 값을 내려면 MA120 기준 앞선 봉 119개가 필요하다.
export const indicatorWarmup = Math.max(...maPeriods) - 1

const indicatorNumber = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 2 })

export function formatIndicator(value: number | null) {
  return value === null ? null : indicatorNumber.format(value)
}

export function sma(closes: readonly number[], period: number): MaPoint[] {
  const result: MaPoint[] = []
  let sum = 0
  for (let index = 0; index < closes.length; index++) {
    sum += closes[index]!
    if (index >= period) sum -= closes[index - period]!
    result.push({ value: index >= period - 1 ? sum / period : null })
  }
  return result
}

export function bollinger(closes: readonly number[], period: number, multiplier: number): BollingerPoint[] {
  return closes.map((_, index) => {
    if (index < period - 1) return { upper: null, middle: null, lower: null }
    const window = closes.slice(index - period + 1, index + 1)
    const middle = window.reduce((total, close) => total + close, 0) / period
    // 볼린저 원정의대로 표본이 아닌 모표준편차(÷N)를 쓴다.
    const deviation = Math.sqrt(window.reduce((total, close) => total + (close - middle) ** 2, 0) / period)
    return { upper: middle + multiplier * deviation, middle, lower: middle - multiplier * deviation }
  })
}

function rsiValue(gain: number, loss: number) {
  if (loss === 0) return gain > 0 ? 100 : 50
  return 100 - 100 / (1 + gain / loss)
}

export function rsiWilder(closes: readonly number[], period: number): RsiPoint[] {
  const result: RsiPoint[] = closes.map(() => ({ value: null }))
  if (closes.length <= period) return result

  let gain = 0
  let loss = 0
  for (let index = 1; index <= period; index++) {
    const change = closes[index]! - closes[index - 1]!
    gain += Math.max(change, 0)
    loss += Math.max(-change, 0)
  }
  gain /= period
  loss /= period
  result[period] = { value: rsiValue(gain, loss) }

  for (let index = period + 1; index < closes.length; index++) {
    const change = closes[index]! - closes[index - 1]!
    gain = (gain * (period - 1) + Math.max(change, 0)) / period
    loss = (loss * (period - 1) + Math.max(-change, 0)) / period
    result[index] = { value: rsiValue(gain, loss) }
  }
  return result
}

// 첫 값은 시작 위치부터 period개 값의 단순 평균이고 이후 지수 가중한다.
function ema(values: readonly (number | null)[], period: number, start: number) {
  const result: (number | null)[] = values.map(() => null)
  if (values.length < start + period) return result

  let previous = 0
  for (let index = start; index < start + period; index++) previous += values[index]!
  previous /= period
  result[start + period - 1] = previous

  const weight = 2 / (period + 1)
  for (let index = start + period; index < values.length; index++) {
    previous = values[index]! * weight + previous * (1 - weight)
    result[index] = previous
  }
  return result
}

export function macd(closes: readonly number[], fast: number, slow: number, signalPeriod: number): MacdPoint[] {
  const fastLine = ema(closes, fast, 0)
  const slowLine = ema(closes, slow, 0)
  const macdLine = closes.map((_, index) => {
    const slowValue = slowLine[index]
    return slowValue == null ? null : fastLine[index]! - slowValue
  })
  const signalLine = ema(macdLine, signalPeriod, slow - 1)

  return macdLine.map((value, index) => {
    const signal = signalLine[index] ?? null
    return { macd: value, signal, histogram: value === null || signal === null ? null : value - signal }
  })
}

export type IndicatorPane = 'PRICE' | 'RSI' | 'MACD'
export type IndicatorLine = {
  key: string
  group: string
  name?: string
  pane: IndicatorPane
  kind: 'line' | 'histogram'
  color: string
  values: (number | null)[]
}
export type IndicatorLegendEntry = { group: string; color: string; items: { name?: string; value: string | null }[] }

const maColors: Record<MaPeriod, string> = { 5: '#d97706', 20: '#059669', 60: '#7c3aed', 120: '#475569' }
export const rsiLevels = [30, 70] as const

export function indicatorLines(closes: readonly number[], settings: IndicatorSettings): IndicatorLine[] {
  const lines: IndicatorLine[] = []
  for (const period of maPeriods) {
    if (!settings.ma[period]) continue
    lines.push({ key: `ma${period}`, group: `MA${period}`, pane: 'PRICE', kind: 'line', color: maColors[period],
      values: sma(closes, period).map(point => point.value) })
  }
  if (settings.bollinger) {
    const bands = bollinger(closes, 20, 2)
    const band = (key: string, name: string, pick: (point: BollingerPoint) => number | null): IndicatorLine =>
      ({ key, group: 'BB(20,2)', name, pane: 'PRICE', kind: 'line', color: '#0284c7', values: bands.map(pick) })
    lines.push(band('bbUpper', '상', point => point.upper), band('bbMiddle', '중', point => point.middle),
      band('bbLower', '하', point => point.lower))
  }
  if (settings.rsi) {
    lines.push({ key: 'rsi', group: 'RSI(14)', pane: 'RSI', kind: 'line', color: '#9333ea',
      values: rsiWilder(closes, 14).map(point => point.value) })
  }
  if (settings.macd) {
    const points = macd(closes, 12, 26, 9)
    const group = 'MACD(12,26,9)'
    lines.push(
      { key: 'macd', group, pane: 'MACD', kind: 'line', color: '#2563eb', values: points.map(point => point.macd) },
      { key: 'macdSignal', group, name: '시그널', pane: 'MACD', kind: 'line', color: '#ea580c',
        values: points.map(point => point.signal) },
      { key: 'macdHistogram', group, name: '히스토', pane: 'MACD', kind: 'histogram', color: '#94a3b8',
        values: points.map(point => point.histogram) },
    )
  }
  return lines
}

export function indicatorLegend(lines: readonly IndicatorLine[], index: number): IndicatorLegendEntry[] {
  const entries: IndicatorLegendEntry[] = []
  for (const line of lines) {
    let entry = entries[entries.length - 1]
    if (entry?.group !== line.group) {
      entry = { group: line.group, color: line.color, items: [] }
      entries.push(entry)
    }
    entry.items.push({ name: line.name, value: formatIndicator(line.values[index] ?? null) })
  }
  return entries
}

// 가격 영역이 좁아지지 않도록 패널 하나는 20%, 패널 전체는 40%까지만 쓴다.
export function indicatorPaneHeight(chartHeight: number, panelCount: number) {
  return panelCount ? Math.floor(chartHeight * Math.min(0.2, 0.4 / panelCount)) : 0
}
