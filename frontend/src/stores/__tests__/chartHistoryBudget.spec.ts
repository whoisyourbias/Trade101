import { describe, expect, it } from 'vitest'
import type { Bar } from '@/types/stockDetail'
import { chartHistoryByteLimit, chartHistoryFits, withinChartHistoryBytes } from '../chartHistoryBudget'

describe('과거 차트 보유 한도', () => {
  it('예약 합계가 32MiB와 같으면 허용하고 1바이트 초과를 막는다', () => {
    expect(withinChartHistoryBytes(chartHistoryByteLimit - 10, 9)).toBe(true)
    expect(withinChartHistoryBytes(chartHistoryByteLimit - 10, 10)).toBe(true)
    expect(withinChartHistoryBytes(chartHistoryByteLimit - 10, 11)).toBe(false)
  })

  it('행 상한 이전에 조립과 병합 예약이 32MiB를 넘으면 거절한다', () => {
    const bar: Bar = { startDate: '2026-01-01', endDate: '2026-01-01', time: '2026-01-01T01:00:00Z',
      open: 1, high: 1, low: 1, close: 1, volume: 1, status: 'FINAL' }
    const existing = Array.from({ length: 93_600 }, () => ({ ...bar }))
    expect(chartHistoryFits('SECOND', [[], existing])).toBe(true)
    expect(chartHistoryFits('SECOND', [[], existing, existing])).toBe(true)
    const pending = Array.from({ length: 192 }, () => ({ ...bar }))
    expect(chartHistoryFits('SECOND', [[], existing], pending)).toBe(false)
  })

  it('재확보 중 같은 봉 객체는 한 번만 세고 복사한 봉은 별도로 센다', () => {
    const rows: Bar[] = Array.from({ length: 60_000 }, (_, i) => ({
      startDate: '2026-01-01', endDate: '2026-01-01', time: new Date(i * 1000).toISOString(),
      open: 1, high: 1, low: 1, close: 1, volume: 1, status: 'FINAL',
    }))
    expect(chartHistoryFits('SECOND', [[], rows, rows.slice()])).toBe(true)
    expect(chartHistoryFits('SECOND', [[], rows, rows.map(row => ({ ...row }))])).toBe(false)
  })

  it('겹치는 뷰는 원본 전체를 한 번만 계산하고 복제본과 동시 예약은 더한다', () => {
    const capacity = 8 * 1024 * 1024
    const source = new Uint8Array(capacity)
    const views = [source.subarray(0, 4), new DataView(source.buffer, 2, 8)]
    const available = chartHistoryByteLimit - capacity
    expect(withinChartHistoryBytes(available - 1, 1, views)).toBe(true)
    expect(withinChartHistoryBytes(available, 1, views)).toBe(false)
    const copied = [...views, source.slice()]
    expect(withinChartHistoryBytes(available - capacity, 0, copied)).toBe(true)
    expect(withinChartHistoryBytes(available - capacity, 1, copied)).toBe(false)
    expect(chartHistoryFits('SECOND', [[], []], [], [...copied, source.slice(), source.slice()])).toBe(false)
  })

  it('월봉 보유량에 도달한 뒤 유입되는 페이지는 거절한다', () => {
    const bar: Bar = { startDate: '2026-01-01', endDate: '2026-01-31',
      open: 1, high: 1, low: 1, close: 1, volume: 1, status: 'FINAL' }
    const existing = Array.from({ length: 1024 }, () => ({ ...bar }))
    expect(chartHistoryFits('MONTH', [[], existing])).toBe(true)
    expect(chartHistoryFits('MONTH', [[], existing], [{ ...bar }])).toBe(false)
    expect(chartHistoryFits('SECOND', [[], existing], [{ ...bar }])).toBe(true)
  })

  it('아직 조립하지 않은 여러 조각을 다음 조각과 동시에 계수한다', () => {
    const bar: Bar = { startDate: '2026-01-01', endDate: '2026-01-31',
      open: 1, high: 1, low: 1, close: 1, volume: 1, status: 'FINAL' }
    const existing = Array.from({ length: 1020 }, () => ({ ...bar }))
    const first = [{ ...bar }]
    const second = [{ ...bar }, { ...bar }]
    expect(chartHistoryFits('MONTH', [[], existing, [], first, second], [{ ...bar }])).toBe(true)
    expect(chartHistoryFits('MONTH', [[], existing, [], first, second], [{ ...bar }, { ...bar }])).toBe(false)
  })
})
