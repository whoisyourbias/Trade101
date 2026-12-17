import { describe, expect, it } from 'vitest'
import {
  cci, disparity, dmi, envelope, ichimoku, obv, parabolicSar, psychology, stochasticSlow, volumeMa, volumeProfile, vwap,
  williamsR, type IndicatorBar,
} from '../indicatorFormulas'

function bar(high: number, low: number, close: number, volume = 100, tradingDay = '2026-12-18'): IndicatorBar {
  return { time: 0, open: close, high, low, close, volume, tradingDay, inProgress: false }
}

// 결정적인 흔들림이 있는 60봉. 기준값은 창을 직접 훑는 단순 계산으로 만든다.
const sample = Array.from({ length: 60 }, (_, index) => {
  const close = 100 + Math.sin(index / 3) * 8 + index * 0.4
  return bar(close + 1 + (index % 3), close - 1 - (index % 2), close, 1_000 + (index % 7) * 50)
})
const window = (index: number, period: number) => sample.slice(index - period + 1, index + 1)
const maxHigh = (index: number, period: number) => Math.max(...window(index, period).map(item => item.high))
const minLow = (index: number, period: number) => Math.min(...window(index, period).map(item => item.low))
const typical = (item: IndicatorBar) => (item.high + item.low + item.close) / 3

describe('가격·거래량 겹침 지표', () => {
  it('거래량 이동평균은 최근 N봉 거래량 평균이다', () => {
    const result = volumeMa([10, 20, 30, 40, 50, 60].map(volume => bar(1, 1, 1, volume)), 5)

    expect(result).toEqual([null, null, null, null, 30, 40])
  })

  it('엔벨로프는 20봉 종가 평균과 그 위아래 6%다', () => {
    const result = envelope(Array.from({ length: 21 }, () => bar(101, 99, 100)), 20, 0.06)

    expect(result.middle[18]).toBeNull()
    expect(result.middle[19]).toBe(100)
    expect(result.upper[19]).toBeCloseTo(106, 9)
    expect(result.lower[20]).toBeCloseTo(94, 9)
  })

  it('일목균형표 각 선은 기간별 고가·저가 중간값이고 후행스팬은 종가다', () => {
    const result = ichimoku(sample, 9, 26, 52)
    const mid = (index: number, period: number) => (maxHigh(index, period) + minLow(index, period)) / 2

    expect(result.conversion[7]).toBeNull()
    expect(result.conversion[8]).toBeCloseTo(mid(8, 9), 9)
    expect(result.base[24]).toBeNull()
    expect(result.base[40]).toBeCloseTo(mid(40, 26), 9)
    expect(result.spanA[40]).toBeCloseTo((mid(40, 9) + mid(40, 26)) / 2, 9)
    expect(result.spanB[50]).toBeNull()
    expect(result.spanB[59]).toBeCloseTo(mid(59, 52), 9)
    expect(result.lagging[10]).toBe(sample[10]!.close)
  })

  it('파라볼릭 SAR은 두 번째 봉으로 추세를 정하고 가격이 SAR을 넘으면 반전한다', () => {
    const result = parabolicSar([bar(10, 8, 9), bar(11, 9, 10.5), bar(12, 10, 11.5), bar(11, 7, 7.5)], 0.02, 0.2)

    expect(result[0]).toBeNull()
    expect(result[1]).toBe(8)
    expect(result[2]).toBe(8)
    expect(result[3]).toBe(12)
  })

  it('파라볼릭 SAR 가속 계수는 0.2를 넘지 않는다', () => {
    const rising = Array.from({ length: 40 }, (_, index) => bar(10 + index + 1, 10 + index - 1, 10 + index))
    const result = parabolicSar(rising, 0.02, 0.2)

    // 가속 상한에 닿은 뒤에는 SAR이 극값(EP)과의 거리의 20%씩만 따라간다.
    const extreme = rising[38]!.high
    const expected = result[38]! + 0.2 * (extreme - result[38]!)
    expect(result[39]).toBeCloseTo(Math.min(expected, rising[38]!.low, rising[37]!.low), 9)
  })

  it('VWAP는 거래일마다 처음부터 누적하고 거래량이 0이면 비운다', () => {
    const result = vwap([
      bar(12, 8, 10, 100, '2026-12-17'), bar(14, 10, 12, 300, '2026-12-17'),
      bar(21, 19, 20, 0, '2026-12-18'), bar(31, 29, 30, 10, '2026-12-18'),
    ])

    expect(result).toEqual([10, 11.5, null, 30])
  })

  it('매물대는 대표가격이 속한 가격대 20구간에 거래량을 더한다', () => {
    const profile = volumeProfile([bar(20, 0, 0.5, 10), bar(20, 0, 19.99, 20), bar(10.5, 9.5, 10, 5)], 20)!

    expect(profile.low).toBe(0)
    expect(profile.high).toBe(20)
    expect(profile.buckets).toHaveLength(20)
    expect(profile.buckets[6]!.volume).toBe(10)
    expect(profile.buckets[13]!.volume).toBe(20)
    expect(profile.buckets[10]!.volume).toBe(5)
    expect(profile.buckets.reduce((total, bucket) => total + bucket.volume, 0)).toBe(35)
  })

  it('매물대는 고가와 저가가 모두 같으면 한 구간이고 봉이 없으면 없다', () => {
    expect(volumeProfile([bar(5, 5, 5, 7), bar(5, 5, 5, 3)], 20)!.buckets).toEqual([{ from: 5, to: 5, volume: 10 }])
    expect(volumeProfile([], 20)).toBeNull()
  })
})

describe('보조 패널 지표', () => {
  it('스토캐스틱 슬로우는 Fast %K의 3봉 평균과 그 3봉 평균이다', () => {
    const { k, d } = stochasticSlow(sample, 5, 3, 3)
    const fast = (index: number) => (sample[index]!.close - minLow(index, 5)) / (maxHigh(index, 5) - minLow(index, 5)) * 100
    const slowK = (index: number) => (fast(index) + fast(index - 1) + fast(index - 2)) / 3

    expect(k[5]).toBeNull()
    expect(k[6]).toBeCloseTo(slowK(6), 9)
    expect(d[7]).toBeNull()
    expect(d[8]).toBeCloseTo((slowK(8) + slowK(7) + slowK(6)) / 3, 9)
  })

  it('DMI는 14봉부터 방향 지표, 27봉부터 ADX를 내고 꾸준히 오르면 +DI만 커진다', () => {
    const rising = Array.from({ length: 40 }, (_, index) => bar(11 + index, 9 + index, 10 + index))
    const { plus, minus, adx } = dmi(rising, 14)

    expect(plus[13]).toBeNull()
    expect(plus[14]).toBeCloseTo(50, 9)
    expect(minus[14]).toBe(0)
    expect(adx[26]).toBeNull()
    expect(adx[27]).toBeCloseTo(100, 9)
    expect(adx[39]).toBeCloseTo(100, 9)
  })

  it('OBV는 첫 봉을 0으로 두고 종가가 오르면 더하고 내리면 뺀다', () => {
    expect(obv([bar(1, 1, 10, 5), bar(1, 1, 11, 6), bar(1, 1, 11, 7), bar(1, 1, 9, 8)])).toEqual([0, 6, 6, -2])
  })

  it('CCI는 대표가격과 20봉 평균의 차이를 평균편차의 0.015배로 나눈다', () => {
    const result = cci(sample, 20)
    const prices = window(40, 20).map(typical)
    const mean = prices.reduce((total, price) => total + price, 0) / 20
    const deviation = prices.reduce((total, price) => total + Math.abs(price - mean), 0) / 20

    expect(result[18]).toBeNull()
    expect(result[40]).toBeCloseTo((typical(sample[40]!) - mean) / (0.015 * deviation), 9)
  })

  it('이격도는 종가를 20봉 평균으로 나눈 백분율이다', () => {
    const flat = Array.from({ length: 20 }, () => bar(101, 99, 100))
    flat.push(bar(111, 109, 110))

    expect(disparity(flat, 20)[19]).toBe(100)
    expect(disparity(flat, 20)[20]).toBeCloseTo(110 / ((19 * 100 + 110) / 20) * 100, 9)
  })

  it('Williams %R은 최근 14봉 최고가 대비 종가 위치를 −100~0으로 낸다', () => {
    const result = williamsR(sample, 14)

    expect(result[12]).toBeNull()
    expect(result[30]).toBeCloseTo((maxHigh(30, 14) - sample[30]!.close) / (maxHigh(30, 14) - minLow(30, 14)) * -100, 9)
  })

  it('투자심리선은 최근 10봉 중 전 봉보다 오른 봉의 비율이다', () => {
    const closes = [10, 11, 10, 11, 12, 13, 12, 13, 14, 15, 16, 15]
    const result = psychology(closes.map(close => bar(close, close, close)), 10)

    expect(result[9]).toBeNull()
    expect(result[10]).toBe(80)
    expect(result[11]).toBe(70)
  })

  it('고가와 저가가 계속 같아 분모가 0이면 그 봉 값을 비운다', () => {
    const flat = Array.from({ length: 30 }, () => bar(100, 100, 100))

    expect(stochasticSlow(flat, 5, 3, 3).k.every(value => value === null)).toBe(true)
    expect(williamsR(flat, 14).every(value => value === null)).toBe(true)
    expect(cci(flat, 20).every(value => value === null)).toBe(true)
  })
})
