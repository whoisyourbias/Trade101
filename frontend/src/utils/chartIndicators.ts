import type {
  BollingerPoint, IndicatorKind, IndicatorPlacement, MaPeriod, MacdPoint, MaPoint, RsiPoint,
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
