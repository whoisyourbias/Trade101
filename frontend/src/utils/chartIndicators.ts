import type {
  Bar, BollingerPoint, IndicatorGroup, IndicatorKind, IndicatorSettings, Interval, MaPeriod, MacdPoint, MaPoint,
  PanelKind, RsiPoint,
} from '@/types/stockDetail'
import {
  cci, disparity, dmi, envelope, ichimoku, obv, parabolicSar, psychology, stochasticSlow, volumeMa, vwap, williamsR,
  type IndicatorBar,
} from './indicatorFormulas'

export type { IndicatorBar } from './indicatorFormulas'

export const maPeriods: readonly MaPeriod[] = [5, 20, 60, 120]

type IndicatorDefinition = { kind: IndicatorKind; group: IndicatorGroup; label: string; intervals?: readonly Interval[] }

// 메뉴 순서이자 묶음 정의. 제공 주기를 적지 않은 지표는 1초봉을 제외한 모든 주기에서 쓴다.
export const indicatorDefinitions: readonly IndicatorDefinition[] = [
  { kind: 'MA', group: 'PRICE', label: '이동평균선' },
  { kind: 'BOLLINGER', group: 'PRICE', label: '볼린저밴드(20, 2)' },
  { kind: 'ENVELOPE', group: 'PRICE', label: '엔벨로프(20, 6%)' },
  { kind: 'ICHIMOKU', group: 'PRICE', label: '일목균형표(9, 26, 52)' },
  { kind: 'SAR', group: 'PRICE', label: '파라볼릭 SAR' },
  { kind: 'VOLUME_PROFILE', group: 'PRICE', label: '매물대' },
  { kind: 'VWAP', group: 'PRICE', label: 'VWAP', intervals: ['MINUTE', 'HOUR'] },
  { kind: 'VOLUME_MA', group: 'VOLUME', label: '거래량 이동평균(5, 20)' },
  { kind: 'RSI', group: 'PANEL', label: 'RSI(14)' },
  { kind: 'MACD', group: 'PANEL', label: 'MACD(12, 26, 9)' },
  { kind: 'STOCHASTIC', group: 'PANEL', label: '스토캐스틱 슬로우(5, 3, 3)' },
  { kind: 'DMI', group: 'PANEL', label: 'DMI/ADX(14)' },
  { kind: 'OBV', group: 'PANEL', label: 'OBV' },
  { kind: 'CCI', group: 'PANEL', label: 'CCI(20)' },
  { kind: 'DISPARITY', group: 'PANEL', label: '이격도(20)' },
  { kind: 'WILLIAMS_R', group: 'PANEL', label: 'Williams %R(14)' },
  { kind: 'PSYCHOLOGY', group: 'PANEL', label: '투자심리선(10)' },
]

export function indicatorAvailable(kind: IndicatorKind, interval: Interval) {
  if (interval === 'SECOND') return false
  const intervals = indicatorDefinitions.find(definition => definition.kind === kind)?.intervals
  return !intervals || intervals.includes(interval)
}

// 모든 지표가 표시 첫 봉부터 값을 내려면 MA120 기준 앞선 봉 119개가 필요하다(일목 선행스팬2는 77개).
export const indicatorWarmup = Math.max(...maPeriods) - 1

const indicatorNumber = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 2 })
const seoulDay = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' })

export function toIndicatorBars(bars: readonly Bar[]): IndicatorBar[] {
  return bars.map(bar => ({
    time: bar.time ? Date.parse(bar.time) / 1000 : bar.startDate,
    open: bar.open, high: bar.high, low: bar.low, close: bar.close, volume: bar.volume,
    tradingDay: bar.time ? seoulDay.format(new Date(bar.time)) : bar.startDate,
    inProgress: bar.status !== 'FINAL',
  }))
}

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

export type IndicatorPane = 'PRICE' | 'VOLUME' | PanelKind
export type IndicatorLine = {
  key: string
  group: string
  name?: string
  pane: IndicatorPane
  kind: 'line' | 'histogram' | 'points'
  color: string
  values: (number | null)[]
  // 값 배열의 i번째를 입력 봉 i + shift 위치에 그린다(일목 선행스팬 +26, 후행스팬 −26).
  shift?: number
  levels?: readonly number[]
  range?: { min: number; max: number }
}
export type IndicatorLegendEntry = {
  group: string
  color: string
  items: { name?: string; value: string | null }[]
  note?: string
}

export const panelOrder: readonly PanelKind[] = [
  'RSI', 'MACD', 'STOCHASTIC', 'DMI', 'OBV', 'CCI', 'DISPARITY', 'WILLIAMS_R', 'PSYCHOLOGY',
]
const maColors: Record<MaPeriod, string> = { 5: '#d97706', 20: '#059669', 60: '#7c3aed', 120: '#475569' }
const percentRange = { min: 0, max: 100 }
export const ichimokuShift = 26

type LineInput = Omit<IndicatorLine, 'kind'> & { kind?: IndicatorLine['kind'] }
function line(input: LineInput): IndicatorLine {
  return { kind: 'line', ...input }
}

export function lineValueAt(line: IndicatorLine, position: number) {
  return line.values[position - (line.shift ?? 0)] ?? null
}

export function indicatorLines(bars: readonly IndicatorBar[], settings: IndicatorSettings, interval: Interval): IndicatorLine[] {
  const closes = bars.map(bar => bar.close)
  const lines: IndicatorLine[] = []
  for (const period of maPeriods) {
    if (!settings.ma[period]) continue
    lines.push(line({ key: `ma${period}`, group: `MA${period}`, pane: 'PRICE', color: maColors[period],
      values: sma(closes, period).map(point => point.value) }))
  }
  if (settings.bollinger) {
    const bands = bollinger(closes, 20, 2)
    const band = (key: string, name: string, pick: (point: BollingerPoint) => number | null) =>
      line({ key, group: 'BB(20,2)', name, pane: 'PRICE', color: '#0284c7', values: bands.map(pick) })
    lines.push(band('bbUpper', '상', point => point.upper), band('bbMiddle', '중', point => point.middle),
      band('bbLower', '하', point => point.lower))
  }
  if (settings.envelope) {
    const bands = envelope(bars, 20, 0.06)
    const group = 'ENV(20,6%)'
    lines.push(line({ key: 'envUpper', group, name: '상', pane: 'PRICE', color: '#c9a227', values: bands.upper }),
      line({ key: 'envMiddle', group, name: '중', pane: 'PRICE', color: '#8a6d00', values: bands.middle }),
      line({ key: 'envLower', group, name: '하', pane: 'PRICE', color: '#c9a227', values: bands.lower }))
  }
  if (settings.ichimoku) {
    const cloud = ichimoku(bars, 9, 26, 52)
    const group = '일목(9,26,52)'
    lines.push(line({ key: 'ichiConversion', group, name: '전환', pane: 'PRICE', color: '#e03250', values: cloud.conversion }),
      line({ key: 'ichiBase', group, name: '기준', pane: 'PRICE', color: '#246bea', values: cloud.base }),
      line({ key: 'ichiLagging', group, name: '후행', pane: 'PRICE', color: '#2e9e5b', values: cloud.lagging,
        shift: -ichimokuShift }),
      line({ key: 'ichiSpanA', group, name: '선행1', pane: 'PRICE', color: '#f08a9a', values: cloud.spanA,
        shift: ichimokuShift }),
      line({ key: 'ichiSpanB', group, name: '선행2', pane: 'PRICE', color: '#7fa7f0', values: cloud.spanB,
        shift: ichimokuShift }))
  }
  if (settings.sar) {
    lines.push(line({ key: 'sar', group: 'SAR', pane: 'PRICE', kind: 'points', color: '#7a3fd1',
      values: parabolicSar(bars, 0.02, 0.2) }))
  }
  if (settings.vwap && indicatorAvailable('VWAP', interval)) {
    lines.push(line({ key: 'vwap', group: 'VWAP', pane: 'PRICE', color: '#d9480f', values: vwap(bars) }))
  }
  if (settings.volumeMa) {
    const group = '거래량MA(5,20)'
    lines.push(line({ key: 'volumeMa5', group, name: '5', pane: 'VOLUME', color: '#f2a541', values: volumeMa(bars, 5) }),
      line({ key: 'volumeMa20', group, name: '20', pane: 'VOLUME', color: '#5134c4', values: volumeMa(bars, 20) }))
  }
  if (settings.rsi) {
    lines.push(line({ key: 'rsi', group: 'RSI(14)', pane: 'RSI', color: '#9333ea', levels: [30, 70], range: percentRange,
      values: rsiWilder(closes, 14).map(point => point.value) }))
  }
  if (settings.macd) {
    const points = macd(closes, 12, 26, 9)
    const group = 'MACD(12,26,9)'
    lines.push(
      line({ key: 'macd', group, pane: 'MACD', color: '#2563eb', values: points.map(point => point.macd) }),
      line({ key: 'macdSignal', group, name: '시그널', pane: 'MACD', color: '#ea580c', values: points.map(point => point.signal) }),
      line({ key: 'macdHistogram', group, name: '히스토', pane: 'MACD', kind: 'histogram', color: '#94a3b8',
        values: points.map(point => point.histogram) }),
    )
  }
  if (settings.stochastic) {
    const { k, d } = stochasticSlow(bars, 5, 3, 3)
    const group = 'Stoch(5,3,3)'
    lines.push(line({ key: 'stochK', group, name: '%K', pane: 'STOCHASTIC', color: '#e03250', values: k,
      levels: [20, 80], range: percentRange }),
    line({ key: 'stochD', group, name: '%D', pane: 'STOCHASTIC', color: '#246bea', values: d, range: percentRange }))
  }
  if (settings.dmi) {
    const { plus, minus, adx } = dmi(bars, 14)
    const group = 'DMI(14)'
    lines.push(line({ key: 'dmiPlus', group, name: '+DI', pane: 'DMI', color: '#e03250', values: plus,
      levels: [20], range: percentRange }),
    line({ key: 'dmiMinus', group, name: '−DI', pane: 'DMI', color: '#246bea', values: minus, range: percentRange }),
    line({ key: 'adx', group, name: 'ADX', pane: 'DMI', color: '#2b2f3a', values: adx, range: percentRange }))
  }
  if (settings.obv) lines.push(line({ key: 'obv', group: 'OBV', pane: 'OBV', color: '#2e9e5b', values: obv(bars) }))
  if (settings.cci) {
    lines.push(line({ key: 'cci', group: 'CCI(20)', pane: 'CCI', color: '#b5179e', values: cci(bars, 20), levels: [-100, 100] }))
  }
  if (settings.disparity) {
    lines.push(line({ key: 'disparity', group: '이격도(20)', pane: 'DISPARITY', color: '#0b7285',
      values: disparity(bars, 20), levels: [100] }))
  }
  if (settings.williamsR) {
    lines.push(line({ key: 'williamsR', group: 'W%R(14)', pane: 'WILLIAMS_R', color: '#5c940d', values: williamsR(bars, 14),
      levels: [-80, -20], range: { min: -100, max: 0 } }))
  }
  if (settings.psychology) {
    lines.push(line({ key: 'psychology', group: '심리도(10)', pane: 'PSYCHOLOGY', color: '#e8590c',
      values: psychology(bars, 10), levels: [25, 75], range: percentRange }))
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
    entry.items.push({ name: line.name, value: formatIndicator(lineValueAt(line, index)) })
  }
  return entries
}

// 보조 패널은 개수와 관계없이 같은 높이로 쌓고 차트를 아래로 늘려 가격 영역을 지킨다.
export const indicatorPanelHeight = 96

function isoDay(date: Date) {
  return date.toISOString().slice(0, 10)
}

// 일목 선행스팬을 그릴 미래 위치. 일봉은 주말만 건너뛰고 공휴일은 고려하지 않는다.
export function futureTimes(last: string | number, interval: Interval, count: number): (string | number)[] {
  const times: (string | number)[] = []
  if (typeof last === 'number') {
    const step = interval === 'HOUR' ? 3_600 : 60
    for (let index = 1; index <= count; index++) times.push(last + step * index)
    return times
  }
  const date = new Date(last + 'T00:00:00Z')
  const day = date.getUTCDate()
  for (let index = 1; times.length < count; index++) {
    if (interval === 'MONTH') {
      const next = new Date(Date.UTC(date.getUTCFullYear(), date.getUTCMonth() + index, 1))
      const lastDay = new Date(Date.UTC(next.getUTCFullYear(), next.getUTCMonth() + 1, 0)).getUTCDate()
      next.setUTCDate(Math.min(day, lastDay))
      times.push(isoDay(next))
    } else if (interval === 'WEEK') {
      times.push(isoDay(new Date(date.getTime() + index * 7 * 86_400_000)))
    } else {
      const next = new Date(date.getTime() + index * 86_400_000)
      if (next.getUTCDay() !== 0 && next.getUTCDay() !== 6) times.push(isoDay(next))
    }
  }
  return times
}
