// 고가·저가·거래량을 쓰는 보조지표 계산. 값을 낼 수 없는 봉은 null이다.
export type IndicatorBar = {
  time: string | number
  open: number
  high: number
  low: number
  close: number
  volume: number
  tradingDay: string
  inProgress: boolean
}
export type Series = (number | null)[]

function blank(length: number): Series {
  return Array.from({ length }, () => null)
}

// 앞쪽 null을 건너뛰고 연속된 period개 값이 모이면 단순 평균을 낸다.
export function average(values: readonly (number | null)[], period: number): Series {
  const result = blank(values.length)
  let sum = 0
  let count = 0
  for (let index = 0; index < values.length; index++) {
    const value = values[index]
    if (value == null) {
      sum = 0
      count = 0
      continue
    }
    sum += value
    count++
    if (count > period) sum -= values[index - period]!
    if (count >= period) result[index] = sum / period
  }
  return result
}

// 단조 덱으로 창 안의 최댓값(또는 최솟값)을 O(n)에 구한다.
function rolling(values: readonly number[], period: number, larger: (a: number, b: number) => boolean): Series {
  const result = blank(values.length)
  const deque: number[] = []
  for (let index = 0; index < values.length; index++) {
    while (deque.length && !larger(values[deque[deque.length - 1]!]!, values[index]!)) deque.pop()
    deque.push(index)
    if (deque[0]! <= index - period) deque.shift()
    if (index >= period - 1) result[index] = values[deque[0]!]!
  }
  return result
}

export function highest(bars: readonly IndicatorBar[], period: number) {
  return rolling(bars.map(bar => bar.high), period, (a, b) => a > b)
}

export function lowest(bars: readonly IndicatorBar[], period: number) {
  return rolling(bars.map(bar => bar.low), period, (a, b) => a < b)
}

function typical(bar: IndicatorBar) {
  return (bar.high + bar.low + bar.close) / 3
}

function ratio(numerator: number, denominator: number) {
  return denominator === 0 ? null : numerator / denominator
}

export function volumeMa(bars: readonly IndicatorBar[], period: number) {
  return average(bars.map(bar => bar.volume), period)
}

export function envelope(bars: readonly IndicatorBar[], period: number, percent: number) {
  const middle = average(bars.map(bar => bar.close), period)
  return {
    middle,
    upper: middle.map(value => value === null ? null : value * (1 + percent)),
    lower: middle.map(value => value === null ? null : value * (1 - percent)),
  }
}

function midpoint(bars: readonly IndicatorBar[], period: number) {
  const high = highest(bars, period)
  const low = lowest(bars, period)
  return high.map((value, index) => value === null ? null : (value + low[index]!) / 2)
}

// 선행스팬은 계산한 봉에서 26봉 뒤에, 후행스팬은 26봉 앞에 그린다(그리기 위치 이동은 호출부의 shift).
export function ichimoku(bars: readonly IndicatorBar[], conversionPeriod: number, basePeriod: number, spanPeriod: number) {
  const conversion = midpoint(bars, conversionPeriod)
  const base = midpoint(bars, basePeriod)
  return {
    conversion,
    base,
    spanA: conversion.map((value, index) => value === null || base[index] === null ? null : (value + base[index]!) / 2),
    spanB: midpoint(bars, spanPeriod),
    lagging: bars.map(bar => bar.close) as Series,
  }
}

// 두 번째 봉 종가가 첫 봉 이상이면 상승으로 시작한다. 시작점에 따라 이후 값이 달라진다.
export function parabolicSar(bars: readonly IndicatorBar[], step: number, maximum: number): Series {
  const result = blank(bars.length)
  if (bars.length < 2) return result
  const [first, second] = [bars[0]!, bars[1]!]
  let rising = second.close >= first.close
  let sar = rising ? Math.min(first.low, second.low) : Math.max(first.high, second.high)
  let extreme = rising ? Math.max(first.high, second.high) : Math.min(first.low, second.low)
  let factor = step
  result[1] = sar
  for (let index = 2; index < bars.length; index++) {
    const bar = bars[index]!
    const previous = bars[index - 1]!
    const older = bars[index - 2]!
    sar += factor * (extreme - sar)
    sar = rising ? Math.min(sar, previous.low, older.low) : Math.max(sar, previous.high, older.high)
    if (rising ? bar.low < sar : bar.high > sar) {
      rising = !rising
      sar = extreme
      extreme = rising ? bar.high : bar.low
      factor = step
    } else if (rising ? bar.high > extreme : bar.low < extreme) {
      extreme = rising ? bar.high : bar.low
      factor = Math.min(factor + step, maximum)
    }
    result[index] = sar
  }
  return result
}

// 거래일이 바뀌면 누적을 처음부터 다시 한다.
export function vwap(bars: readonly IndicatorBar[]): Series {
  let day: string | undefined
  let priceVolume = 0
  let volume = 0
  return bars.map(bar => {
    if (bar.tradingDay !== day) {
      day = bar.tradingDay
      priceVolume = 0
      volume = 0
    }
    priceVolume += typical(bar) * bar.volume
    volume += bar.volume
    return ratio(priceVolume, volume)
  })
}

export type VolumeBucket = { from: number; to: number; volume: number }
export type VolumeProfile = { low: number; high: number; buckets: VolumeBucket[] }

export function volumeProfile(bars: readonly IndicatorBar[], count: number): VolumeProfile | null {
  if (!bars.length) return null
  const low = Math.min(...bars.map(bar => bar.low))
  const high = Math.max(...bars.map(bar => bar.high))
  const size = high > low ? count : 1
  const width = (high - low) / size
  const buckets = Array.from({ length: size }, (_, index) => ({
    from: low + width * index, to: index === size - 1 ? high : low + width * (index + 1), volume: 0,
  }))
  for (const bar of bars) {
    const index = width ? Math.min(size - 1, Math.floor((typical(bar) - low) / width)) : 0
    buckets[index]!.volume += bar.volume
  }
  return { low, high, buckets }
}

export function stochasticSlow(bars: readonly IndicatorBar[], period: number, smoothK: number, smoothD: number) {
  const high = highest(bars, period)
  const low = lowest(bars, period)
  const fast = bars.map((bar, index) => {
    if (high[index] === null) return null
    const value = ratio(bar.close - low[index]!, high[index]! - low[index]!)
    return value === null ? null : value * 100
  })
  const k = average(fast, smoothK)
  return { k, d: average(k, smoothD) }
}

// 와일더 평활: 첫 값은 period개 합(또는 평균), 이후 직전 값에서 1/period만큼 갱신한다.
export function dmi(bars: readonly IndicatorBar[], period: number) {
  const plus = blank(bars.length)
  const minus = blank(bars.length)
  const adx = blank(bars.length)
  if (bars.length <= period) return { plus, minus, adx }
  let trSum = 0
  let plusSum = 0
  let minusSum = 0
  let adxValue: number | null = null
  let dxSum = 0
  for (let index = 1; index < bars.length; index++) {
    const bar = bars[index]!
    const previous = bars[index - 1]!
    const tr = Math.max(bar.high - bar.low, Math.abs(bar.high - previous.close), Math.abs(bar.low - previous.close))
    const up = bar.high - previous.high
    const down = previous.low - bar.low
    const plusDm = up > down && up > 0 ? up : 0
    const minusDm = down > up && down > 0 ? down : 0
    if (index <= period) {
      trSum += tr
      plusSum += plusDm
      minusSum += minusDm
      if (index < period) continue
    } else {
      trSum = trSum - trSum / period + tr
      plusSum = plusSum - plusSum / period + plusDm
      minusSum = minusSum - minusSum / period + minusDm
    }
    const plusDi = ratio(plusSum * 100, trSum)
    const minusDi = ratio(minusSum * 100, trSum)
    plus[index] = plusDi
    minus[index] = minusDi
    const dx = plusDi === null || minusDi === null ? 0 : ratio(Math.abs(plusDi - minusDi) * 100, plusDi + minusDi) ?? 0
    if (adxValue === null) {
      dxSum += dx
      if (index === period * 2 - 1) {
        adxValue = dxSum / period
        adx[index] = adxValue
      }
    } else {
      adxValue = (adxValue * (period - 1) + dx) / period
      adx[index] = adxValue
    }
  }
  return { plus, minus, adx }
}

// 시작 봉을 0으로 두므로 값의 크기보다 오르내림을 본다.
export function obv(bars: readonly IndicatorBar[]): Series {
  let total = 0
  return bars.map((bar, index) => {
    const previous = bars[index - 1]
    if (previous && bar.close > previous.close) total += bar.volume
    else if (previous && bar.close < previous.close) total -= bar.volume
    return total
  })
}

export function cci(bars: readonly IndicatorBar[], period: number): Series {
  const prices = bars.map(typical)
  const mean = average(prices, period)
  return prices.map((price, index) => {
    const center = mean[index]
    if (center == null) return null
    let deviation = 0
    for (let offset = index - period + 1; offset <= index; offset++) deviation += Math.abs(prices[offset]! - center)
    return ratio(price - center, 0.015 * (deviation / period))
  })
}

export function disparity(bars: readonly IndicatorBar[], period: number): Series {
  const mean = average(bars.map(bar => bar.close), period)
  return bars.map((bar, index) => mean[index] == null ? null : ratio(bar.close * 100, mean[index]!))
}

export function williamsR(bars: readonly IndicatorBar[], period: number): Series {
  const high = highest(bars, period)
  const low = lowest(bars, period)
  return bars.map((bar, index) => {
    if (high[index] === null) return null
    const value = ratio(high[index]! - bar.close, high[index]! - low[index]!)
    return value === null ? null : value * -100
  })
}

export function psychology(bars: readonly IndicatorBar[], period: number): Series {
  return bars.map((_, index) => {
    if (index < period) return null
    let rises = 0
    for (let offset = index - period + 1; offset <= index; offset++) {
      if (bars[offset]!.close > bars[offset - 1]!.close) rises++
    }
    return rises / period * 100
  })
}
