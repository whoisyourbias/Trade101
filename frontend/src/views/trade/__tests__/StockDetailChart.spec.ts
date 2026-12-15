import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { createChart } from 'lightweight-charts'
import StockDetailChart from '../StockDetailChart.vue'
import type { Bar } from '@/types/stockDetail'

vi.mock('lightweight-charts', () => ({
  CandlestickSeries: 'candles',
  HistogramSeries: 'histogram',
  LineSeries: 'line',
  createChart: vi.fn<() => object>(() => ({
    addSeries: () => ({ setData: () => undefined, applyOptions: () => undefined }),
    panes: () => [],
    applyOptions: () => undefined,
    timeScale: () => ({
      fitContent: () => undefined, getVisibleLogicalRange: () => null,
      subscribeVisibleLogicalRangeChange: () => undefined,
    }),
    subscribeCrosshairMove: () => undefined,
    setCrosshairPosition: () => undefined,
    remove: () => undefined,
  })),
}))

describe('종목 상세 차트 키보드 탐색', () => {
  it('봉 주기 조회 중 배열이 비었다가 시간봉을 받아도 차트 인스턴스를 유지한다', async () => {
    const bar: Bar = { startDate: '2026-12-14', endDate: '2026-12-14', open: 65000, high: 65100,
      low: 64900, close: 65000, status: 'FINAL', volume: 12 }
    const component = mount(StockDetailChart, { props: { bars: [bar], mode: 'candles' } })
    const calls = vi.mocked(createChart).mock.calls.length
    const canvas = component.get('.canvas').element
    try {
      await component.setProps({ bars: [] })
      expect(component.get('.canvas').element).toBe(canvas)
      await component.setProps({ bars: [{ ...bar, time: '2026-12-14T05:00:00Z', close: 65400 }] })
      expect(vi.mocked(createChart)).toHaveBeenCalledTimes(calls)
      expect(component.text()).toContain('65,400원')
    } finally {
      component.unmount()
    }
  })

  it('방향키로 거래일을 선택하고 표시 방식 전환 뒤 같은 거래일의 종가와 거래량을 유지한다', async () => {
    const first: Bar = { startDate: '2026-12-11', endDate: '2026-12-11',
      open: 63000, high: 64000, low: 61000, close: 63500, volume: 41, status: 'FINAL' }
    const last: Bar = { ...first, startDate: '2026-12-14', endDate: '2026-12-14',
      close: 64700, volume: 42, status: 'IN_PROGRESS' }
    const component = mount(StockDetailChart, { props: { bars: [first, last], mode: 'candles' } })
    try {
      expect(component.text()).toContain('진행 중')
      expect(component.text()).toContain('64,700원')

      await component.get('[tabindex="0"]').trigger('keydown', { key: 'ArrowLeft' })
      expect(component.text()).toContain('2026-12-11')
      expect(component.text()).toContain('시가')
      expect(component.text()).toContain('41주')

      await component.setProps({ mode: 'line' })
      expect(component.text()).toContain('63,500원')
      expect(component.text()).toContain('41주')
      expect(component.text()).not.toContain('시가')
    } finally {
      component.unmount()
    }
  })
})
