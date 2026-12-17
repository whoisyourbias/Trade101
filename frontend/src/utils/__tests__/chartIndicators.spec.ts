import { describe, expect, it } from 'vitest'
import {
  bollinger, futureTimes, indicatorAvailable, indicatorDefinitions, indicatorLegend, indicatorLines, indicatorPanelHeight,
  indicatorWarmup, lineValueAt, macd, panelOrder, rsiWilder, sma, toIndicatorBars, type IndicatorBar,
} from '../chartIndicators'
import { defaultSettings } from '@/stores/indicatorSettings'
import type { IndicatorSettings } from '@/types/stockDetail'
import { volumeProfile } from '../indicatorFormulas'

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
    expect(indicatorDefinitions.map(definition => definition.kind)).toEqual([
      'MA', 'BOLLINGER', 'ENVELOPE', 'ICHIMOKU', 'SAR', 'VOLUME_PROFILE', 'VWAP', 'VOLUME_MA',
      'RSI', 'MACD', 'STOCHASTIC', 'DMI', 'OBV', 'CCI', 'DISPARITY', 'WILLIAMS_R', 'PSYCHOLOGY',
    ])
  })

  it('VWAP는 1분·1시간봉에서만, 나머지는 1초봉을 제외한 모든 주기에서 제공한다', () => {
    expect(indicatorAvailable('VWAP', 'MINUTE')).toBe(true)
    expect(indicatorAvailable('VWAP', 'HOUR')).toBe(true)
    expect(indicatorAvailable('VWAP', 'DAY')).toBe(false)
    expect(indicatorAvailable('ICHIMOKU', 'MONTH')).toBe(true)
    expect(indicatorAvailable('RSI', 'SECOND')).toBe(false)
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

const allOff: IndicatorSettings = defaultSettings()
function barsOf(values: readonly number[]): IndicatorBar[] {
  return values.map((close, index) => ({
    time: `2026-01-${String(index + 1).padStart(2, '0')}`, open: close, high: close + 1, low: close - 1, close,
    volume: 100 + index, tradingDay: '2026-01-01', inProgress: false,
  }))
}
const bars = barsOf(closes)

describe('지표 계산 입력', () => {
  it('차트 봉을 계산 입력으로 바꾸며 분봉의 거래일은 한국 날짜다', () => {
    const [intraday, daily] = toIndicatorBars([
      { time: '2026-12-17T15:10:00Z', startDate: '2026-12-17', endDate: '2026-12-17', open: 1, high: 3, low: 1, close: 2,
        volume: 5, status: 'IN_PROGRESS' },
      { startDate: '2026-12-17', endDate: '2026-12-17', open: 1, high: 3, low: 1, close: 2, volume: 5, status: 'FINAL' },
    ])

    expect(intraday).toEqual({ time: Date.parse('2026-12-17T15:10:00Z') / 1000, open: 1, high: 3, low: 1, close: 2,
      volume: 5, tradingDay: '2026-12-18', inProgress: true })
    expect(daily!.time).toBe('2026-12-17')
    expect(daily!.tradingDay).toBe('2026-12-17')
    expect(daily!.inProgress).toBe(false)
  })
})

describe('표시할 지표 선', () => {
  it('꺼진 지표는 계산하지 않고 013 지표 값은 종가로 계산한 값과 같다', () => {
    expect(indicatorLines(bars, allOff, 'DAY')).toEqual([])

    const lines = indicatorLines(bars, { ...allOff, ma: { ...allOff.ma, 5: true }, bollinger: true, rsi: true, macd: true }, 'DAY')

    expect(lines.map(line => [line.key, line.pane, line.kind])).toEqual([
      ['ma5', 'PRICE', 'line'],
      ['bbUpper', 'PRICE', 'line'], ['bbMiddle', 'PRICE', 'line'], ['bbLower', 'PRICE', 'line'],
      ['rsi', 'RSI', 'line'],
      ['macd', 'MACD', 'line'], ['macdSignal', 'MACD', 'line'], ['macdHistogram', 'MACD', 'histogram'],
    ])
    expect(lines[0]!.values).toEqual(sma(closes, 5).map(point => point.value))
    const rsi = lines.find(line => line.key === 'rsi')!
    expect(rsi.values[14]).toBeCloseTo(78.125, 6)
    expect(rsi.levels).toEqual([30, 70])
    expect(rsi.range).toEqual({ min: 0, max: 100 })
  })

  it('보조 패널 지표마다 기준선과 고정 축을 둔다', () => {
    const everything = { ...allOff, stochastic: true, dmi: true, obv: true, cci: true, disparity: true, williamsR: true, psychology: true }
    const lines = indicatorLines(bars, everything, 'DAY')
    const of = (key: string) => lines.find(line => line.key === key)!

    expect([...new Set(lines.map(line => line.pane))]).toEqual(panelOrder.slice(2))
    expect(of('stochK').levels).toEqual([20, 80])
    expect(of('stochK').range).toEqual({ min: 0, max: 100 })
    expect(of('dmiPlus').levels).toEqual([20])
    expect(of('obv').levels).toBeUndefined()
    expect(of('cci').levels).toEqual([-100, 100])
    expect(of('disparity').levels).toEqual([100])
    expect(of('williamsR').range).toEqual({ min: -100, max: 0 })
    expect(of('psychology').levels).toEqual([25, 75])
  })

  it('VWAP는 일봉이면 켜져 있어도 만들지 않고 1분봉이면 만든다', () => {
    expect(indicatorLines(bars, { ...allOff, vwap: true }, 'DAY')).toEqual([])
    expect(indicatorLines(bars, { ...allOff, vwap: true }, 'MINUTE').map(line => line.key)).toEqual(['vwap'])
  })

  it('일목 선행스팬은 26봉 뒤, 후행스팬은 26봉 앞에 그린다', () => {
    const lines = indicatorLines(bars, { ...allOff, ichimoku: true }, 'DAY')
    const of = (key: string) => lines.find(line => line.key === key)!

    expect(of('ichiSpanA').shift).toBe(26)
    expect(of('ichiSpanB').shift).toBe(26)
    expect(of('ichiLagging').shift).toBe(-26)
    expect(lineValueAt(of('ichiLagging'), 0)).toBe(closes[26])
    expect(lineValueAt(of('ichiLagging'), last)).toBeNull()
    expect(lineValueAt(of('ichiSpanA'), last + 26)).toBe(of('ichiSpanA').values[last])
    expect(lineValueAt(of('ichiSpanA'), 30)).toBe(of('ichiSpanA').values[4])
  })

  it('범례는 지표마다 한 줄로 묶고 계산 구간이 부족하면 값을 비운다', () => {
    const lines = indicatorLines(bars, { ...allOff, ma: { ...allOff.ma, 20: true }, macd: true }, 'DAY')

    expect(indicatorLegend(lines, 3)).toEqual([
      { group: 'MA20', color: expect.any(String), items: [{ name: undefined, value: null }] },
      { group: 'MACD(12,26,9)', color: expect.any(String), items: [
        { name: undefined, value: null }, { name: '시그널', value: null }, { name: '히스토', value: null },
      ] },
    ])
    expect(indicatorLegend(lines, last)[0]!.items[0]!.value).toBe('131.35')
  })
})

describe('미래 위치', () => {
  it('분·시간봉은 주기 간격, 일봉은 주말을 건너뛰고 주·월봉은 7일·1개월씩 더한다', () => {
    expect(futureTimes(1_000, 'MINUTE', 2)).toEqual([1_060, 1_120])
    expect(futureTimes(1_000, 'HOUR', 2)).toEqual([4_600, 8_200])
    expect(futureTimes('2026-12-18', 'DAY', 3)).toEqual(['2026-12-21', '2026-12-22', '2026-12-23'])
    expect(futureTimes('2026-12-14', 'WEEK', 2)).toEqual(['2026-12-21', '2026-12-28'])
    expect(futureTimes('2026-01-31', 'MONTH', 2)).toEqual(['2026-02-28', '2026-03-31'])
  })
})

describe('지표 패널 높이', () => {
  it('보조 패널은 개수와 관계없이 고정 높이다', () => {
    expect(indicatorPanelHeight).toBe(96)
  })
})

describe('지표 계산 성능', () => {
  it('보유 상한 8,192봉에서 17종 전체 계산이 50ms 안에 끝난다', () => {
    const many = Array.from({ length: 8_192 }, (_, index) => 50_000 + Math.sin(index / 7) * 900 + index)
    const input = toIndicatorBars(many.map((close, index) => ({
      time: new Date(Date.UTC(2026, 0, 1) + index * 60_000).toISOString(), startDate: '2026-01-01', endDate: '2026-01-01',
      open: close, high: close + 50, low: close - 50, close, volume: 1_000 + index, status: 'FINAL' as const,
    })))
    const everything: IndicatorSettings = { ...defaultSettings(), ma: { 5: true, 20: true, 60: true, 120: true } }
    for (const field of Object.keys(everything) as (keyof IndicatorSettings)[]) {
      if (typeof everything[field] === 'boolean') (everything as Record<string, unknown>)[field] = true
    }
    indicatorLines(input, everything, 'MINUTE')

    // 실행 환경의 일시적 지연을 피하려고 다섯 번 중 중앙값을 본다.
    const durations = Array.from({ length: 5 }, () => {
      const started = performance.now()
      indicatorLines(input, everything, 'MINUTE')
      return performance.now() - started
    }).sort((a, b) => a - b)

    expect(durations[2]).toBeLessThan(50)
  })

  it('화면에 보이는 200봉의 매물대는 1ms 안에 다시 모은다', () => {
    const visible: IndicatorBar[] = Array.from({ length: 200 }, (_, index) => ({
      time: index, open: 100, high: 110 + (index % 9), low: 90 - (index % 7), close: 100 + (index % 13), volume: 1_000 + index,
      tradingDay: '2026-01-01', inProgress: false,
    }))
    volumeProfile(visible, 20)
    const durations = Array.from({ length: 5 }, () => {
      const started = performance.now()
      volumeProfile(visible, 20)
      return performance.now() - started
    }).sort((a, b) => a - b)

    expect(durations[2]).toBeLessThan(1)
  })
})
