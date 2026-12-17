import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import StockDetailChart from '../StockDetailChart.vue'
import type { Bar, IndicatorSettings } from '@/types/stockDetail'
import { sma } from '@/utils/chartIndicators'

type Series = {
  type: string
  pane: number
  options: Record<string, unknown>
  data: unknown[]
  setData: ReturnType<typeof vi.fn<(data: unknown[]) => void>>
  update: ReturnType<typeof vi.fn<(point: unknown) => void>>
  priceLines: number[]
}

const { created, removed } = vi.hoisted(() => ({ created: [] as Series[], removed: [] as Series[] }))

vi.mock('lightweight-charts', () => ({
  CandlestickSeries: 'candles',
  HistogramSeries: 'histogram',
  LineSeries: 'line',
  LineStyle: { Dashed: 2 },
  createChart: () => ({
    addSeries: (type: string, options: Record<string, unknown>, pane = 0) => {
      const series: Series = {
        type, pane, options, data: [], priceLines: [],
        setData: vi.fn<(data: unknown[]) => void>((data) => { series.data = data }),
        update: vi.fn<(point: unknown) => void>(),
      }
      Object.assign(series, {
        applyOptions: () => undefined,
        createPriceLine: ({ price }: { price: number }) => series.priceLines.push(price),
      })
      created.push(series)
      return series
    },
    removeSeries: (series: Series) => removed.push(series),
    panes: () => [],
    applyOptions: () => undefined,
    timeScale: () => ({
      width: () => 400,
      options: () => ({ barSpacing: 5 }),
      subscribeSizeChange: () => undefined,
      fitContent: () => undefined,
      getVisibleLogicalRange: () => null,
      setVisibleLogicalRange: () => undefined,
      scrollToPosition: () => undefined,
      subscribeVisibleLogicalRangeChange: () => undefined,
    }),
    subscribeCrosshairMove: () => undefined,
    clearCrosshairPosition: () => undefined,
    setCrosshairPosition: () => undefined,
    remove: () => undefined,
  }),
}))

const off: IndicatorSettings = {
  version: 1, ma: { 5: false, 20: false, 60: false, 120: false }, bollinger: false, rsi: false, macd: false,
}

function day(index: number, close: number, status: Bar['status'] = 'FINAL'): Bar {
  const date = new Date(Date.UTC(2026, 0, 1 + index)).toISOString().slice(0, 10)
  return { startDate: date, endDate: date, open: close, high: close + 1, low: close - 1, close, volume: 10, status }
}

const bars = Array.from({ length: 40 }, (_, index) => day(index, 100 + (index % 7) * 2 + index))
const indicatorSeries = () => created.filter(series => !removed.includes(series) && series.options.lineWidth === 1)

afterEach(() => {
  created.length = 0
  removed.length = 0
})

describe('종목 상세 차트 보조지표', () => {
  it('이동평균을 켜고 끌 때 지표 시리즈만 더하고 지우며 가격·거래량은 다시 그리지 않는다', async () => {
    const wrapper = mount(StockDetailChart, { props: { bars, mode: 'candles', indicators: off } })
    try {
      const [candles, , volume] = created
      const priceWrites = candles!.setData.mock.calls.length + volume!.setData.mock.calls.length

      await wrapper.setProps({ indicators: { ...off, ma: { ...off.ma, 5: true, 20: true } } })

      const [ma5, ma20] = indicatorSeries()
      expect(indicatorSeries().map(series => [series.type, series.pane])).toEqual([['line', 0], ['line', 0]])
      expect(ma5!.data).toHaveLength(bars.length)
      expect(ma5!.data[3]).toEqual({ time: bars[3]!.startDate })
      expect(ma5!.data[39]).toEqual({ time: bars[39]!.startDate, value: sma(bars.map(bar => bar.close), 5)[39]!.value })
      expect(ma20!.data[19]).toHaveProperty('value')

      await wrapper.setProps({ indicators: { ...off, ma: { ...off.ma, 20: true } } })

      expect(removed).toEqual([ma5])
      expect(candles!.setData.mock.calls.length + volume!.setData.mock.calls.length).toBe(priceWrites)
    } finally {
      wrapper.unmount()
    }
  })

  it('RSI·MACD는 켠 순서와 무관하게 RSI 아래에 MACD 패널을 두고 모두 끄면 패널 시리즈를 지운다', async () => {
    const wrapper = mount(StockDetailChart, { props: { bars, mode: 'line', indicators: { ...off, macd: true } } })
    try {
      expect(indicatorSeries().map(series => [series.type, series.pane])).toEqual([['line', 2], ['line', 2], ['histogram', 2]])

      await wrapper.setProps({ indicators: { ...off, macd: true, rsi: true } })

      const panels = indicatorSeries()
      expect(panels.map(series => [series.type, series.pane])).toEqual([['line', 2], ['line', 3], ['line', 3], ['histogram', 3]])
      expect(panels[0]!.priceLines).toEqual([30, 70])
      const range = (panels[0]!.options.autoscaleInfoProvider as () => { priceRange: object })()
      expect(range.priceRange).toEqual({ minValue: 0, maxValue: 100 })

      await wrapper.setProps({ indicators: off })

      expect(indicatorSeries()).toEqual([])
    } finally {
      wrapper.unmount()
    }
  })

  it('진행 중 봉이 바뀌면 지표 마지막 점만 갱신하고 범례와 봉 상세에 진행 중을 표시한다', async () => {
    const live = [...bars.slice(0, -1), { ...bars[39]!, status: 'IN_PROGRESS' as const }]
    const wrapper = mount(StockDetailChart, { props: { bars: live, mode: 'candles', indicators: { ...off, ma: { ...off.ma, 5: true } } } })
    try {
      const [ma5] = indicatorSeries()
      const writes = ma5!.setData.mock.calls.length
      const changed = [...live.slice(0, -1), { ...live[39]!, close: 500 }]

      await wrapper.setProps({ bars: changed })

      expect(ma5!.setData.mock.calls.length).toBe(writes)
      expect(ma5!.update).toHaveBeenLastCalledWith({
        time: live[39]!.startDate, value: sma(changed.map(bar => bar.close), 5)[39]!.value,
      })
      const legend = wrapper.get('[aria-label="보조지표 값"]')
      expect(legend.text()).toContain('MA5')
      expect(legend.text()).toContain('진행 중')
      expect(wrapper.get('.inspection').text()).toContain('MA5')
    } finally {
      wrapper.unmount()
    }
  })

  it('봉이 기간보다 적으면 범례와 봉 상세에 계산 구간 부족을 표시한다', () => {
    const wrapper = mount(StockDetailChart, { props: { bars: bars.slice(0, 10), mode: 'candles', indicators: { ...off, ma: { ...off.ma, 20: true } } } })
    try {
      expect(wrapper.get('[aria-label="보조지표 값"]').text()).toMatch(/MA20\s*계산 구간 부족/)
      expect(wrapper.get('.inspection').text()).toContain('계산 구간 부족')
    } finally {
      wrapper.unmount()
    }
  })

  it('지표를 제공하지 않는 주기에서는 구성과 무관하게 지표를 그리지 않는다', async () => {
    const wrapper = mount(StockDetailChart, { props: { bars, mode: 'candles', indicators: { ...off, rsi: true } } })
    try {
      expect(indicatorSeries()).toHaveLength(1)
      await wrapper.setProps({ indicators: undefined })
      expect(indicatorSeries()).toEqual([])
      expect(wrapper.find('[aria-label="보조지표 값"]').exists()).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })

  it('계산용 이전 봉이 119개 이상이면 표시 첫 봉부터 모든 지표 값을 내고 그 구간은 그리지 않는다', async () => {
    const context = Array.from({ length: 130 }, (_, index) => day(index - 130, 90 + (index % 11)))
    const shown = bars.slice(0, 10)
    const all = { ...off, ma: { 5: true, 20: true, 60: true, 120: true }, bollinger: true, rsi: true, macd: true }
    const wrapper = mount(StockDetailChart, { props: { bars: shown, mode: 'candles', indicators: all } })
    try {
      const [candles, , volume] = created
      const priceWrites = candles!.setData.mock.calls.length + volume!.setData.mock.calls.length
      const ma120 = indicatorSeries()[3]!
      expect(ma120.data[0]).toEqual({ time: shown[0]!.startDate })

      await wrapper.setProps({ contextBars: context })

      const closes = [...context, ...shown].map(bar => bar.close)
      expect(ma120.data).toHaveLength(shown.length)
      expect(ma120.data[0]).toEqual({ time: shown[0]!.startDate, value: sma(closes, 120)[130]!.value })
      for (const series of indicatorSeries()) {
        expect(series.data).toHaveLength(shown.length)
        expect(series.data[0]).toHaveProperty('value')
      }
      expect(candles!.setData.mock.calls.length + volume!.setData.mock.calls.length).toBe(priceWrites)
    } finally {
      wrapper.unmount()
    }
  })

  it('계산용 봉이 표시 이력으로 옮겨져도 경계의 지표 값은 전체를 한 번에 계산한 값과 같다', async () => {
    const context = bars.slice(0, 25)
    const shown = bars.slice(25)
    const wrapper = mount(StockDetailChart, {
      props: { bars: shown, mode: 'line', contextBars: context, indicators: { ...off, ma: { ...off.ma, 20: true } } },
    })
    try {
      const [ma20] = indicatorSeries()
      const boundary = ma20!.data[0]

      await wrapper.setProps({ bars, contextBars: [] })

      expect(ma20!.data[25]).toEqual(boundary)
      expect(boundary).toEqual({ time: bars[25]!.startDate, value: sma(bars.map(bar => bar.close), 20)[25]!.value })
    } finally {
      wrapper.unmount()
    }
  })
})
