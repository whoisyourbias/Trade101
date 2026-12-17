import { describe, expect, it } from 'vitest'
import {
  bollinger, indicatorDefinitions, indicatorLegend, indicatorLines, indicatorPaneHeight, indicatorWarmup, macd, rsiWilder, sma,
} from '../chartIndicators'
import type { IndicatorSettings } from '@/types/stockDetail'

// 기준값은 Decimal(정밀도 50) 별도 계산 후 고정했다. RSI 첫 값은 손으로 검산했다.
const closes = [
  100, 102, 101, 105, 107, 106, 104, 108, 111, 110, 109, 113, 115, 114, 118, 117, 116, 120, 122,
  121, 119, 123, 126, 125, 124, 128, 130, 129, 127, 131, 133, 132, 135, 134, 136, 138, 137, 139,
  141, 140,
]
const last = closes.length - 1

describe('지표 정의', () => {
  it('계산용 이전 봉 목표는 가장 긴 MA120의 앞선 봉 119개다', () => {
    expect(indicatorWarmup).toBe(119)
    expect(indicatorDefinitions.map(definition => definition.kind)).toEqual(['MA', 'BOLLINGER', 'RSI', 'MACD'])
  })
})

describe('단순 이동평균', () => {
  it('기간 미만 구간은 null이고 이후는 최근 N 종가 평균이다', () => {
    const result = sma(closes, 5)
    expect(result).toHaveLength(closes.length)
    expect(result.slice(0, 4).every(point => point.value === null)).toBe(true)
    expect(result[4]!.value).toBeCloseTo(103, 6)
    expect(result.slice(-3).map(point => point.value)).toEqual([136.8, 138.2, 139])
    expect(sma(closes, 20)[19]!.value).toBeCloseTo(110.95, 6)
    expect(sma(closes, 20)[last]!.value).toBeCloseTo(131.35, 6)
  })

  it('MA60·MA120은 앞선 봉이 59개·119개 있어야 첫 값을 낸다', () => {
    const rising = Array.from({ length: 130 }, (_, index) => index + 1)
    expect(sma(rising, 60)[58]!.value).toBeNull()
    expect(sma(rising, 60)[59]!.value).toBeCloseTo(30.5, 6)
    expect(sma(rising, 120)[118]!.value).toBeNull()
    expect(sma(rising, 120)[119]!.value).toBeCloseTo(60.5, 6)
    expect(sma(rising, 120)[129]!.value).toBeCloseTo(70.5, 6)
  })

  it('봉이 기간보다 적으면 전부 null이다', () => {
    expect(sma([1, 2, 3], 5).every(point => point.value === null)).toBe(true)
    expect(sma([], 5)).toEqual([])
  })
})

describe('볼린저밴드', () => {
  it('20봉 단순 평균 ± 모표준편차 2배다', () => {
    const result = bollinger(closes, 20, 2)
    expect(result[18]).toEqual({ upper: null, middle: null, lower: null })
    expect(result[19]!.upper).toBeCloseTo(124.238717, 5)
    expect(result[19]!.middle).toBeCloseTo(110.95, 6)
    expect(result[19]!.lower).toBeCloseTo(97.661283, 5)
    expect(result[last]!.upper).toBeCloseTo(143.437597, 5)
    expect(result[last]!.lower).toBeCloseTo(119.262403, 5)
  })
})

describe('와일더 RSI', () => {
  it('인덱스 14에서 첫 값을 내고 이후 직전 평균에 1/14씩 반영한다', () => {
    const result = rsiWilder(closes, 14)
    expect(result[13]!.value).toBeNull()
    expect(result[14]!.value).toBeCloseTo(78.125, 6)
    expect(result[15]!.value).toBeCloseTo(75.581395, 5)
    expect(result[last]!.value).toBeCloseTo(74.189384, 5)
  })

  it('하락이 없으면 100, 변동이 없으면 50이다', () => {
    const up = Array.from({ length: 20 }, (_, index) => 100 + index)
    expect(rsiWilder(up, 14)[19]!.value).toBe(100)
    const flat = Array.from({ length: 20 }, () => 100)
    expect(rsiWilder(flat, 14)[19]!.value).toBe(50)
  })
})

describe('MACD', () => {
  it('EMA는 SMA로 시작하고 MACD는 인덱스 25, 시그널은 33부터 나온다', () => {
    const result = macd(closes, 12, 26, 9)
    expect(result[24]).toEqual({ macd: null, signal: null, histogram: null })
    expect(result[25]!.macd).toBeCloseTo(7.380546, 5)
    expect(result[25]!.signal).toBeNull()
    expect(result[32]!.signal).toBeNull()
    expect(result[33]!.signal).toBeCloseTo(7.292339, 5)
    expect(result[last]!.macd).toBeCloseTo(7.124488, 5)
    expect(result[last]!.signal).toBeCloseTo(7.203421, 5)
    expect(result[last]!.histogram).toBeCloseTo(-0.078933, 5)
  })
})

const allOff: IndicatorSettings = {
  version: 1, ma: { 5: false, 20: false, 60: false, 120: false }, bollinger: false, rsi: false, macd: false,
}

describe('표시할 지표 선', () => {
  it('꺼진 지표는 계산하지 않고 켜진 지표만 가격·RSI·MACD 영역별 선으로 만든다', () => {
    expect(indicatorLines(closes, allOff)).toEqual([])

    const lines = indicatorLines(closes, { ...allOff, ma: { ...allOff.ma, 5: true }, bollinger: true, rsi: true, macd: true })

    expect(lines.map(line => [line.key, line.pane, line.kind])).toEqual([
      ['ma5', 'PRICE', 'line'],
      ['bbUpper', 'PRICE', 'line'], ['bbMiddle', 'PRICE', 'line'], ['bbLower', 'PRICE', 'line'],
      ['rsi', 'RSI', 'line'],
      ['macd', 'MACD', 'line'], ['macdSignal', 'MACD', 'line'], ['macdHistogram', 'MACD', 'histogram'],
    ])
    expect(lines[0]!.values).toEqual(sma(closes, 5).map(point => point.value))
    expect(lines.find(line => line.key === 'rsi')!.values[14]).toBeCloseTo(78.125, 6)
  })

  it('범례는 지표마다 한 줄로 묶고 계산 구간이 부족하면 값을 비운다', () => {
    const lines = indicatorLines(closes, { ...allOff, ma: { ...allOff.ma, 20: true }, macd: true })

    expect(indicatorLegend(lines, 3)).toEqual([
      { group: 'MA20', color: expect.any(String), items: [{ name: undefined, value: null }] },
      { group: 'MACD(12,26,9)', color: expect.any(String), items: [
        { name: undefined, value: null }, { name: '시그널', value: null }, { name: '히스토', value: null },
      ] },
    ])
    expect(indicatorLegend(lines, last)[0]!.items[0]!.value).toBe('131.35')
  })
})

describe('지표 패널 높이', () => {
  it('패널 하나는 차트 높이의 20%이고 패널 합계는 40%를 넘지 않는다', () => {
    expect(indicatorPaneHeight(500, 1)).toBe(100)
    expect(indicatorPaneHeight(401, 2) * 2).toBeLessThanOrEqual(401 * 0.4)
    expect(indicatorPaneHeight(400, 0)).toBe(0)
  })
})

describe('지표 계산 성능', () => {
  it('보유 상한 8,192봉에서 네 지표 전체 계산이 16ms 안에 끝난다', () => {
    const many = Array.from({ length: 8_192 }, (_, index) => 50_000 + Math.sin(index / 7) * 900 + index)
    const everything: IndicatorSettings = {
      version: 1, ma: { 5: true, 20: true, 60: true, 120: true }, bollinger: true, rsi: true, macd: true,
    }
    indicatorLines(many, everything)

    // 실행 환경의 일시적 지연을 피하려고 다섯 번 중 중앙값을 본다.
    const durations = Array.from({ length: 5 }, () => {
      const started = performance.now()
      indicatorLines(many, everything)
      return performance.now() - started
    }).sort((a, b) => a - b)

    expect(durations[2]).toBeLessThan(16)
  })
})
