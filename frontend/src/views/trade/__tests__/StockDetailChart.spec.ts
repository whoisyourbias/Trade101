import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { createChart } from 'lightweight-charts'
import StockDetailChart from '../StockDetailChart.vue'
import { defaultSettings } from '@/stores/indicatorSettings'
import type { Bar } from '@/types/stockDetail'

const { scale, setSeriesData, seriesOptions, chartOptions } = vi.hoisted(() => ({
  seriesOptions: vi.fn<(options: object) => void>(),
  chartOptions: vi.fn<(options: object) => void>(),
  setSeriesData: vi.fn<(series: string, data: unknown[]) => void>(),
  scale: {
    width: vi.fn<() => number>(() => 400),
    options: vi.fn<() => { barSpacing: number }>(() => ({ barSpacing: 4.75 })),
    timeToCoordinate: vi.fn<(time: number | string) => number | null>(),
    subscribeSizeChange: vi.fn<(callback: () => void) => void>(),
    fitContent: vi.fn<() => void>(), getVisibleLogicalRange: vi.fn<() => { from: number; to: number } | null>(() => null),
    setVisibleLogicalRange: vi.fn<(range: { from: number; to: number }) => void>(), scrollToPosition: vi.fn<(position: number, animated: boolean) => void>(),
    subscribeVisibleLogicalRangeChange: vi.fn<(callback: (range: { from: number; to: number }) => void) => void>(),
  },
}))

vi.mock('lightweight-charts', () => ({
  CandlestickSeries: 'candles',
  HistogramSeries: 'histogram',
  LineSeries: 'line',
  createChart: vi.fn<() => object>(() => ({
    addSeries: vi.fn<(series: string, options: object, pane?: number) => object>((series: string) => ({
      setData: (data: unknown[]) => setSeriesData(series, data),
      applyOptions: seriesOptions,
      update: () => undefined,
      createPriceLine: () => undefined,
      attachPrimitive: () => undefined,
      detachPrimitive: () => undefined,
    })),
    removeSeries: () => undefined,
    panes: () => [],
    applyOptions: chartOptions,
    timeScale: () => scale,
    subscribeCrosshairMove: () => undefined,
    clearCrosshairPosition: () => undefined,
    setCrosshairPosition: () => undefined,
    remove: () => undefined,
  })),
}))

describe('종목 상세 거래량', () => {
  it.each(['candles', 'line'] as const)('%s 첫 수신 전에는 빈 데이터를 그리지 않고 선택 해제 때는 두 계열을 지운다', async mode => {
    setSeriesData.mockClear()
    seriesOptions.mockClear()
    scale.fitContent.mockClear()
    const component = mount(StockDetailChart, { props: { bars: [], mode } })
    try {
      const results = vi.mocked(createChart).mock.results
      const chart = results[results.length - 1]!.value
      for (const series of ['candles', 'line']) {
        expect(chart.addSeries).toHaveBeenCalledWith(series, expect.objectContaining({ visible: series === mode }))
      }
      expect(seriesOptions).not.toHaveBeenCalled()
      expect(setSeriesData).not.toHaveBeenCalled()
      expect(scale.fitContent).not.toHaveBeenCalled()
      const bar: Bar = { startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 66,
        low: 64, close: 66, status: 'FINAL', volume: 12 }
      await component.setProps({ bars: [bar] })
      expect(setSeriesData.mock.calls.map(([series]) => series)).toEqual([mode, 'histogram'])
      setSeriesData.mockClear()
      await component.setProps({ bars: [] })
      expect(setSeriesData.mock.calls).toEqual([[mode, []], ['histogram', []]])
    } finally {
      component.unmount()
    }
  })

  it('캔들에서 종가 선으로 바꿔도 과거 논리 범위와 거래량을 유지한다', async () => {
    const bars: Bar[] = Array.from({ length: 192 }, (_, i) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, i)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 66,
      low: 64, close: 66, status: 'FINAL', volume: i + 1,
    }))
    const wrapper = mount(StockDetailChart, { props: { bars, mode: 'candles' } })
    const range = { from: 48, to: 99 }
    scale.getVisibleLogicalRange.mockReturnValue(range)
    scale.subscribeVisibleLogicalRangeChange.mock.lastCall?.[0](range)
    await wrapper.vm.$nextTick()
    const requests = wrapper.emitted('requestHistory')?.length ?? 0
    setSeriesData.mockClear()
    try {
      await wrapper.setProps({ mode: 'line' })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith(range)
      expect(setSeriesData).toHaveBeenLastCalledWith('line', expect.any(Array))
      expect(setSeriesData.mock.calls.some(([series]) => series === 'histogram')).toBe(false)
      expect(wrapper.emitted('requestHistory')?.length ?? 0).toBe(requests)
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      wrapper.unmount()
    }
  })

  it.each(['candles', 'line'] as const)('%s에서 마지막 거래량 기준선이 작은 막대를 덮지 않는다', mode => {
    const component = mount(StockDetailChart, { props: { bars: [], mode } })
    try {
      const results = vi.mocked(createChart).mock.results
      const chart = results[results.length - 1]!.value
      expect(chart.addSeries).toHaveBeenCalledWith('histogram', expect.objectContaining({
        priceLineVisible: false,
      }), 1)
    } finally {
      component.unmount()
    }
  })
})

describe('종목 상세 차트 키보드 탐색', () => {
  it('왼쪽 경계에 닿기 전에 선조회하고 과거 위치에서 최신으로 복귀한다', async () => {
    const bars: Bar[] = Array.from({ length: 192 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65000, high: 65100,
      low: 64900, close: 65000, status: 'FINAL', volume: 12,
    }))
    const component = mount(StockDetailChart, { props: { bars, mode: 'candles' } })
    try {
      scale.getVisibleLogicalRange.mockReturnValue({ from: 31, to: 80 })
      scale.subscribeVisibleLogicalRangeChange.mock.lastCall?.[0]({ from: 31, to: 80 })
      await component.vm.$nextTick()
      expect(component.emitted('requestHistory')).toHaveLength(1)
      const initial = component.get('.inspection strong').text()
      await component.get('.inspection').trigger('keydown', { key: 'ArrowLeft' })
      expect(component.get('.inspection strong').text()).not.toBe(initial)
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 142, to: 191 })
      expect(component.find('button.latest').exists()).toBe(false)
      scale.subscribeVisibleLogicalRangeChange.mock.lastCall?.[0]({ from: 31, to: 80 })
      await component.vm.$nextTick()
      await component.get('button.latest').trigger('click')
      expect(component.get('.inspection strong').text()).toBe(initial)
      expect(scale.scrollToPosition).toHaveBeenCalledExactlyOnceWith(0, false)
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('앞에 붙은 186봉은 이동으로 세지 않고 반전하면 이전 방향의 대기를 취소한다', async () => {
    const bars: Bar[] = Array.from({ length: 378 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    const component = mount(StockDetailChart, { props: { bars: bars.slice(186), mode: 'candles' } })
    try {
      const change = scale.subscribeVisibleLogicalRangeChange.mock.lastCall![0]
      const initial = { from: 70, to: 119 }
      scale.getVisibleLogicalRange.mockReturnValue(initial)
      change(initial)
      expect(component.emitted('requestHistory')).toHaveLength(1)
      await component.setProps({ bars })
      expect(component.emitted('visibleStart')?.slice(-1)[0]).toEqual([bars[256]!.time, bars[305]!.time, undefined])
      change({ from: 60, to: 109 })
      expect(component.emitted('requestHistory')).toHaveLength(2)
      const cancellations = component.emitted('cancelHistoryDemand')?.length ?? 0
      change({ from: 65, to: 114 })
      expect(component.emitted('cancelHistoryDemand')).toHaveLength(cancellations + 1)
      expect(component.emitted('requestHistory')).toHaveLength(2)
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('오래된 2천 봉을 보유해도 최신 화면에 필요한 부분만 각 계열에 전달한다', () => {
    setSeriesData.mockClear()
    const bars: Bar[] = Array.from({ length: 2000 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65000, high: 65100,
      low: 64900, close: 65000, status: 'FINAL', volume: 12,
    }))
    const component = mount(StockDetailChart, { props: { bars, mode: 'candles' } })
    try {
      const prices = setSeriesData.mock.calls.find(([series]) => series === 'candles')?.[1]
      const volumes = setSeriesData.mock.calls.find(([series]) => series === 'histogram')?.[1]
      expect(prices).toHaveLength(385)
      expect(volumes).toHaveLength(385)
      expect(prices?.[384]).toMatchObject({ time: Date.parse(bars[1999]!.time!) / 1000 })
      expect(volumes?.[384]).toMatchObject({ time: Date.parse(bars[1999]!.time!) / 1000 })
    } finally {
      component.unmount()
    }
  })

  it.each([
    { gesture: '휠', factor: Math.exp(120 / 600) },
    { gesture: '핀치', factor: 1.25 },
  ])('$gesture 축소 중 이력이 늦게 도착하면 요청한 폭을 다시 적용한다', async ({ gesture, factor }) => {
    const bars: Bar[] = Array.from({ length: 30 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.setVisibleLogicalRange.mockClear()
    const component = mount(StockDetailChart, { props: { bars: bars.slice(10), mode: 'candles', historyState: 'loading' } })
    try {
      scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 19 })
      const canvas = component.get('.canvas')
      if (gesture === '휠') {
        await canvas.trigger('wheel', { deltaY: 120, clientX: 80 })
      } else {
        await canvas.trigger('touchstart', { touches: [{ clientX: 30, clientY: 30 }, { clientX: 130, clientY: 30 }] })
        await canvas.trigger('touchmove', { touches: [{ clientX: 40, clientY: 30 }, { clientX: 120, clientY: 30 }] })
        await canvas.trigger('touchend', { touches: [] })
      }
      await new Promise<void>(resolve => requestAnimationFrame(() => resolve()))
      expect(scale.setVisibleLogicalRange.mock.lastCall?.[0]).toMatchObject({ from: 0, to: 19 })
      await component.setProps({ bars })
      const expanded = scale.setVisibleLogicalRange.mock.lastCall?.[0]
      expect(expanded?.from).toBeGreaterThan(0)
      expect(expanded!.to - expanded!.from).toBeCloseTo(19 * factor)
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('뒤이은 반대 방향 휠이 아직 채워지지 않은 이전 축소 목표를 취소한다', async () => {
    const bars: Bar[] = Array.from({ length: 30 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.setVisibleLogicalRange.mockClear()
    const component = mount(StockDetailChart, { props: { bars: bars.slice(10), mode: 'candles', historyState: 'loading' } })
    try {
      const canvas = component.get('.canvas')
      scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 19 })
      await canvas.trigger('wheel', { deltaY: 120, clientX: 80 })
      await new Promise<void>(resolve => requestAnimationFrame(() => resolve()))
      await canvas.trigger('wheel', { deltaY: -120, clientX: 240 })
      await new Promise<void>(resolve => requestAnimationFrame(() => resolve()))
      const beforePrepend = scale.setVisibleLogicalRange.mock.lastCall?.[0]
      expect(beforePrepend!.to - beforePrepend!.from).toBeCloseTo(19 * Math.exp(-120 / 600))
      scale.getVisibleLogicalRange.mockReturnValue(beforePrepend!)
      await component.setProps({ bars })
      const afterPrepend = scale.setVisibleLogicalRange.mock.lastCall?.[0]
      expect(afterPrepend!.to - afterPrepend!.from).toBeCloseTo(beforePrepend!.to - beforePrepend!.from)
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('과거 이력을 기다리던 축소 목표는 차트가 좁아지면 새 가격 영역의 한도를 적용한다', async () => {
    const bars: Bar[] = Array.from({ length: 30 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.setVisibleLogicalRange.mockClear()
    const component = mount(StockDetailChart, { props: { bars: bars.slice(10), mode: 'candles', historyState: 'loading' } })
    try {
      scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 19 })
      await component.get('.canvas').trigger('wheel', { deltaY: 120, clientX: 80 })
      await new Promise<void>(resolve => requestAnimationFrame(() => resolve()))
      scale.width.mockReturnValue(40)
      expect(scale.subscribeSizeChange.mock.lastCall).toBeDefined()
      scale.subscribeSizeChange.mock.lastCall?.[0]()
      await new Promise<void>(resolve => requestAnimationFrame(() => resolve()))
      const resized = scale.setVisibleLogicalRange.mock.lastCall?.[0]
      expect(resized!.to - resized!.from + 1).toBeLessThanOrEqual(10)
    } finally {
      scale.width.mockReturnValue(400)
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('이력 끝이 확인된 화면에서도 누른 위치부터 첫 이동 거리 전체를 반영한다', async () => {
    const bars: Bar[] = Array.from({ length: 100 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.getVisibleLogicalRange.mockReturnValue({ from: 80, to: 99 })
    const component = mount(StockDetailChart, { props: { bars, mode: 'candles', historyState: 'end' } })
    try {
      const canvas = component.get('.canvas')
      scale.setVisibleLogicalRange.mockClear()
      await canvas.trigger('pointerdown', { clientX: 30, buttons: 1, isPrimary: true })
      await canvas.trigger('pointermove', { clientX: 70, buttons: 1, isPrimary: true })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 78, to: 97 })
      await canvas.trigger('pointermove', { clientX: 110, buttons: 1, isPrimary: true })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 76, to: 95 })
      await canvas.trigger('pointerup')
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('장기 이력 안에서 연속 이동할 때 가격과 거래량을 매번 다시 등록하지 않는다', async () => {
    const bars: Bar[] = Array.from({ length: 4096 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: index,
    }))
    scale.getVisibleLogicalRange.mockReturnValue(null)
    const component = mount(StockDetailChart, { props: { bars, mode: 'candles' } })
    try {
      const canvas = component.get('.canvas')
      scale.getVisibleLogicalRange.mockReturnValue({ from: 284, to: 383 })
      await canvas.trigger('pointerdown', { clientX: 0, buttons: 1, isPrimary: true })
      // Cross the buffer boundary once and continue within the new buffer.
      await canvas.trigger('pointermove', { clientX: 2000, buttons: 1, isPrimary: true })
      const range = scale.setVisibleLogicalRange.mock.lastCall![0]
      scale.getVisibleLogicalRange.mockReturnValue(range)
      setSeriesData.mockClear()
      for (const clientX of [2040, 2080, 2120]) {
        await canvas.trigger('pointermove', { clientX, buttons: 1, isPrimary: true })
      }
      expect(setSeriesData).not.toHaveBeenCalled()
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: range.from - 30, to: range.to - 30 })
      await canvas.trigger('pointerup')
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('다음 그리기 전에 들어온 연속 확대와 반전은 마지막 요청 배율에서 이어진다', async () => {
    const bars: Bar[] = Array.from({ length: 100 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.getVisibleLogicalRange.mockReturnValue({ from: 20, to: 39 })
    const component = mount(StockDetailChart, { props: { bars, mode: 'candles' } })
    try {
      const canvas = component.get('.canvas')
      for (const [deltaY, exponent] of [[-120, -0.2], [-120, -0.4], [120, -0.2], [120, 0]] as const) {
        await canvas.trigger('wheel', { deltaY, clientX: 50 })
        const range = scale.setVisibleLogicalRange.mock.lastCall![0]
        expect(range.to - range.from).toBeCloseTo(19 * Math.exp(exponent))
      }
      // The actual chart may correct the target when constrained by a boundary.
      scale.getVisibleLogicalRange.mockReturnValue({ from: 20, to: 30 })
      scale.subscribeVisibleLogicalRangeChange.mock.lastCall![0]({ from: 20, to: 30 })
      await canvas.trigger('wheel', { deltaY: -120, clientX: 50 })
      const corrected = scale.setVisibleLogicalRange.mock.lastCall![0]
      expect(corrected.to - corrected.from).toBeCloseTo(10 * Math.exp(-0.2))
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('화면 안에서 확대할 때 포인터의 봉 중심을 반 봉 보정해 한 번에 적용한다', async () => {
    const bars: Bar[] = Array.from({ length: 100 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.getVisibleLogicalRange.mockReturnValue({ from: 20, to: 39 })
    const component = mount(StockDetailChart, { props: { bars, mode: 'candles' } })
    try {
      scale.setVisibleLogicalRange.mockClear()
      setSeriesData.mockClear()
      await component.get('.canvas').trigger('wheel', { deltaY: -120, clientX: 50 })
      const range = scale.setVisibleLogicalRange.mock.lastCall![0]
      expect((22 - range.from + 0.5) * 400 / (range.to - range.from + 1)).toBeCloseTo(50)
      expect(scale.setVisibleLogicalRange).toHaveBeenCalledTimes(1)
      expect(setSeriesData).not.toHaveBeenCalled()
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('새 판에서 사라진 기준 봉을 가장 가까운 유효 시각으로 대체하며 좌표와 폭을 보존한다', async () => {
    const bars: Bar[] = Array.from({ length: 100 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.getVisibleLogicalRange.mockReturnValue({ from: 10.25, to: 29.25 })
    const component = mount(StockDetailChart, { props: { bars, mode: 'candles', historyState: 'loading' } })
    try {
      await component.setProps({ bars: [...bars.slice(0, 10), ...bars.slice(15)] })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 9.25, to: 28.25 })
      scale.getVisibleLogicalRange.mockReturnValue({ from: 9.25, to: 28.25 })
      await component.setProps({ bars: bars.slice(15) })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 0, to: 19 })
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('최초 화면 양끝이 보일 때 시작한 드래그도 페이지마다 원래 과거 목표로 이어진다', async () => {
    const bars: Bar[] = Array.from({ length: 120 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.setVisibleLogicalRange.mockClear()
    scale.width.mockReturnValue(400)
    scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 19 })
    const component = mount(StockDetailChart, { props: { bars: bars.slice(100), mode: 'candles', historyState: 'loading' } })
    try {
      const canvas = component.get('.canvas')
      await canvas.trigger('pointerdown', { clientX: 0, buttons: 1, isPrimary: true })
      await canvas.trigger('pointermove', { clientX: 1600, buttons: 1, isPrimary: true })
      await canvas.trigger('pointerup')
      await component.setProps({ bars: bars.slice(60) })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 0, to: 19 })
      await component.setProps({ bars: bars.slice(10) })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 10, to: 29 })
    } finally {
      scale.width.mockReturnValue(400)
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it.each(['candles', 'line'] as const)('%s 첫 그리기보다 선조회가 빨라도 최신 192봉을 유지한다', async mode => {
    const bars: Bar[] = Array.from({ length: 384 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.width.mockReturnValue(912)
    const component = mount(StockDetailChart, { props: { bars: [], mode, historyState: 'idle' } })
    try {
      // fitContent가 적용되기 전에는 이전 배율의 96개만 보이는 것으로 보고된다.
      scale.getVisibleLogicalRange.mockReturnValueOnce(null).mockReturnValue({ from: 96, to: 191 })
      await component.setProps({ bars: bars.slice(192) })
      await component.setProps({ bars })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 192, to: 383 })
      expect(component.emitted('visibleStart')?.slice(-1)[0]?.slice(0, 2)).toEqual([bars[192]!.time, bars[383]!.time])
      expect(component.emitted('requestHistory')).toHaveLength(2)
    } finally {
      scale.width.mockReturnValue(400)
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it.each(['candles', 'line'] as const)('%s 기간 맞춤과 가격축 너비 변경 시 봉 간격을 4px 이상 유지한다', async mode => {
    const bars: Bar[] = Array.from({ length: 288 }, (_, index) => {
      const day = new Date(Date.UTC(2026, 0, index + 1)).toISOString().slice(0, 10)
      return { startDate: day, endDate: day, open: 65, high: 65, low: 65, close: 65, status: 'FINAL', volume: 12 }
    })
    scale.width.mockReturnValue(366)
    const component = mount(StockDetailChart, { props: { bars, mode, fitRevision: 0 } })
    try {
      scale.setVisibleLogicalRange.mockClear()
      await component.setProps({ fitRevision: 1 })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 197, to: 287 })
      scale.width.mockReturnValue(346)
      scale.subscribeSizeChange.mock.lastCall?.[0]()
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 202, to: 287 })
      const past = { from: 60, to: 145 }
      scale.getVisibleLogicalRange.mockReturnValue(past)
      scale.subscribeVisibleLogicalRangeChange.mock.lastCall?.[0](past)
      scale.width.mockReturnValue(320)
      scale.setVisibleLogicalRange.mockClear()
      scale.subscribeSizeChange.mock.lastCall?.[0]()
      expect(scale.setVisibleLogicalRange).not.toHaveBeenCalled()
      scale.options.mockReturnValueOnce({ barSpacing: 3.72 })
      scale.subscribeSizeChange.mock.lastCall?.[0]()
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 66, to: 145 })
    } finally {
      scale.width.mockReturnValue(400)
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('이력을 붙일 때는 보이는 가격과 거래량만 바꾸고 보기 전환 시 이전 가격을 비운다', async () => {
    const bars: Bar[] = Array.from({ length: 4 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    const component = mount(StockDetailChart, { props: { bars: bars.slice(2), mode: 'candles' } })
    try {
      seriesOptions.mockClear()
      chartOptions.mockClear()
      setSeriesData.mockClear()
      await component.setProps({ bars })
      expect(seriesOptions).not.toHaveBeenCalled()
      expect(chartOptions).not.toHaveBeenCalled()
      expect(setSeriesData.mock.calls.map(([series]) => series)).toEqual(['candles', 'histogram'])
      setSeriesData.mockClear()
      await component.setProps({ mode: 'line' })
      expect(setSeriesData).toHaveBeenCalledWith('candles', [])
      expect(setSeriesData.mock.calls.map(([series]) => series)).toEqual(['candles', 'line'])
      expect(seriesOptions).toHaveBeenCalledTimes(2)
      expect(chartOptions).not.toHaveBeenCalled()
      await component.setProps({ bars: [{ ...bars[0]!, time: undefined }] })
      expect(chartOptions).toHaveBeenCalledWith({ timeScale: { timeVisible: false, secondsVisible: false } })
    } finally {
      component.unmount()
    }
  })

  it('목표를 채운 직후 다음 페이지가 그리기보다 먼저 와도 드래그한 시점을 보존한다', async () => {
    const bars: Bar[] = Array.from({ length: 80 }, (_, index) => ({
      time: new Date(Date.UTC(2026, 11, 14, 5, 0, index)).toISOString(),
      startDate: '2026-12-14', endDate: '2026-12-14', open: 65, high: 65,
      low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.width.mockReturnValue(400)
    scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 19 })
    const component = mount(StockDetailChart, { props: { bars: bars.slice(60), mode: 'candles', historyState: 'loading' } })
    try {
      const canvas = component.get('.canvas')
      await canvas.trigger('pointerdown', { clientX: 0, buttons: 1, isPrimary: true })
      await canvas.trigger('pointermove', { clientX: 800, buttons: 1, isPrimary: true })
      await canvas.trigger('pointerup')
      await component.setProps({ bars: bars.slice(40) })
      await component.setProps({ bars: bars.slice(20) })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 0, to: 19 })
      // setData 직후에는 이전 화면의 위치를 반환하고 다음 그리기에서 요청 범위가 적용된다.
      scale.getVisibleLogicalRange.mockReturnValue({ from: 20, to: 39 })
      await component.setProps({ bars })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 20, to: 39 })
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('과거 도달 직후 이력 완료와 최신 가격이 함께 와도 최신 추적을 다시 켜지 않는다', async () => {
    const bars: Bar[] = Array.from({ length: 432 }, (_, index) => ({
      startDate: new Date(Date.UTC(2018, 0, 1 + 7 * index)).toISOString().slice(0, 10),
      endDate: new Date(Date.UTC(2018, 0, 5 + 7 * index)).toISOString().slice(0, 10),
      open: 65, high: 66, low: 65, close: 65, status: 'FINAL', volume: 12,
    }))
    scale.width.mockReturnValue(912)
    scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 47 })
    const component = mount(StockDetailChart, { props: { bars: bars.slice(384), mode: 'line', historyState: 'loading' } })
    try {
      const canvas = component.get('.canvas')
      await canvas.trigger('pointerdown', { clientX: 0, buttons: 1, isPrimary: true })
      await canvas.trigger('pointermove', { clientX: 1824, buttons: 1, isPrimary: true })
      await canvas.trigger('pointerup')
      await component.setProps({ bars: bars.slice(192) })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 96, to: 143 })
      scale.getVisibleLogicalRange.mockReturnValue({ from: 192, to: 239 })
      await component.setProps({ historyState: 'idle' })
      await component.setProps({ bars: [...bars.slice(192, -1), { ...bars[431]!, close: 66 }] })
      await component.setProps({ bars })
      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 288, to: 335 })
    } finally {
      scale.width.mockReturnValue(400)
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('미확인 초 구간을 가격선으로 잇지 않고 확인되면 실제 봉만 연결한다', async () => {
    setSeriesData.mockClear()
    const first: Bar = { time: '2026-12-14T00:00:00Z', startDate: '2026-12-14', endDate: '2026-12-14',
      open: 65000, high: 65000, low: 65000, close: 65000, status: 'FINAL', volume: 12 }
    const second = { ...first, time: '2026-12-14T00:00:11Z' }
    const component = mount(StockDetailChart, { props: { bars: [first, second], mode: 'line',
      unverifiedRanges: [{ from: '2026-12-14T00:00:01Z', through: second.time }],
    } })
    try {
      expect(setSeriesData.mock.calls.filter(([series]) => series === 'line').map(([, data]) => data.length))
        .toEqual([1])
      setSeriesData.mockClear()
      await component.setProps({ unverifiedRanges: [] })
      expect(setSeriesData.mock.calls.filter(([series]) => series === 'line').map(([, data]) => data.length))
        .toEqual([2])
    } finally {
      component.unmount()
    }
  })

  it.each(['candles', 'line'] as const)('미확인 간극과 확인된 무거래를 %s 화면에서 구별한다', async mode => {
    const first: Bar = { time: '2026-12-14T00:00:00Z', startDate: '2026-12-14', endDate: '2026-12-14',
      open: 65, high: 65, low: 65, close: 65, status: 'FINAL', volume: 12 }
    const second = { ...first, time: '2026-12-14T00:00:11Z', volume: 34 }
    const from = '2026-12-14T00:00:01Z'
    scale.timeToCoordinate.mockImplementation(time => time === Date.parse(first.time!) / 1000 ? 10 : 30)
    scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 1 })
    const component = mount(StockDetailChart, {
      props: { bars: [first, second], mode, unverifiedRanges: [{ from, through: second.time }] },
    })
    try {
      await component.vm.$nextTick()
      expect(component.find('.history-gap').exists()).toBe(true)
      expect(component.text()).toContain('이전 거래 이력이 확인되지 않았습니다.')
      const histogram = setSeriesData.mock.calls.filter(([name]) => name === 'histogram').slice(-1)[0]?.[1]
      expect(histogram).toMatchObject([{ time: Date.parse(second.time) / 1000, value: 34 }])
      await component.setProps({ historyState: 'error' })
      expect(component.find('.history-gap').exists()).toBe(true)

      await component.setProps({ unverifiedRanges: [] })
      expect(component.find('.history-gap').exists()).toBe(false)
      expect(setSeriesData.mock.calls.filter(([name]) => name === 'histogram').slice(-1)[0]?.[1])
        .toMatchObject([{ value: 12 }, { value: 34 }])
      await component.setProps({ bars: [first, { ...first, time: from, volume: 17 }, second] })
      expect(component.find('.history-gap').exists()).toBe(false)
      expect(setSeriesData.mock.calls.filter(([name]) => name === 'histogram').slice(-1)[0]?.[1])
        .toMatchObject([{ value: 12 }, { value: 17 }, { value: 34 }])
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      scale.timeToCoordinate.mockReset()
      component.unmount()
    }
  })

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

  it('일목을 켜고 최신 화면을 따라갈 때 봉을 다시 받아도 실제 봉 구간은 그대로 두고 미래 26봉만 오른쪽에 붙인다', async () => {
    const days: Bar[] = Array.from({ length: 40 }, (_, index) => {
      const date = new Date(Date.UTC(2026, 0, 1 + index)).toISOString().slice(0, 10)
      return { startDate: date, endDate: date, open: 100, high: 101, low: 99, close: 100, status: 'FINAL', volume: 10 }
    })
    const indicators = { ...defaultSettings(), ichimoku: true }
    scale.getVisibleLogicalRange.mockReturnValue(null)
    const component = mount(StockDetailChart, { props: { bars: days, mode: 'candles', interval: 'DAY', indicators } })
    try {
      scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 65 })
      scale.setVisibleLogicalRange.mockClear()

      await component.setProps({ bars: days.map(bar => ({ ...bar })) })

      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 0, to: 65 })
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })

  it('최신 화면을 따라가는 중 계산용 이전 봉이 와서 미래 구름이 생기면 실제 봉 폭은 그대로 두고 오른쪽에 미래 26봉을 붙인다', async () => {
    const days: Bar[] = Array.from({ length: 22 }, (_, index) => {
      const date = new Date(Date.UTC(2026, 1, 1 + index)).toISOString().slice(0, 10)
      return { startDate: date, endDate: date, open: 100, high: 101 + (index % 3), low: 99, close: 100, status: 'FINAL', volume: 10 }
    })
    const context: Bar[] = Array.from({ length: 130 }, (_, index) => {
      const date = new Date(Date.UTC(2025, 6, 1 + index)).toISOString().slice(0, 10)
      return { startDate: date, endDate: date, open: 100, high: 102, low: 98, close: 100, status: 'FINAL', volume: 10 }
    })
    scale.getVisibleLogicalRange.mockReturnValue(null)
    const component = mount(StockDetailChart, {
      props: { bars: days, mode: 'candles', interval: 'DAY', indicators: { ...defaultSettings(), ichimoku: true } },
    })
    try {
      scale.getVisibleLogicalRange.mockReturnValue({ from: 0, to: 21 })
      scale.setVisibleLogicalRange.mockClear()

      await component.setProps({ contextBars: context })

      expect(scale.setVisibleLogicalRange).toHaveBeenLastCalledWith({ from: 0, to: 47 })
    } finally {
      scale.getVisibleLogicalRange.mockReturnValue(null)
      component.unmount()
    }
  })
})
