import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import StockDetailChart from '../StockDetailChart.vue'
import { defaultSettings } from '@/stores/indicatorSettings'
import type { Bar, IndicatorSettings } from '@/types/stockDetail'
import { futureTimes, sma } from '@/utils/chartIndicators'

type Series = {
  type: string
  pane: number
  options: Record<string, unknown>
  data: unknown[]
  setData: ReturnType<typeof vi.fn<(data: unknown[]) => void>>
  update: ReturnType<typeof vi.fn<(point: unknown) => void>>
  priceLines: number[]
  primitives: unknown[]
}

const { created, removed, stretch } = vi.hoisted(() => ({
  created: [] as Series[], removed: [] as Series[], stretch: new Map<number, number>(),
}))

vi.mock('lightweight-charts', () => ({
  CandlestickSeries: 'candles',
  HistogramSeries: 'histogram',
  LineSeries: 'line',
  LineStyle: { Dashed: 2 },
  createChart: () => ({
    addSeries: (type: string, options: Record<string, unknown>, pane = 0) => {
      const series: Series = {
        type, pane, options, data: [], priceLines: [], primitives: [],
        setData: vi.fn<(data: unknown[]) => void>((data) => { series.data = data }),
        update: vi.fn<(point: unknown) => void>(),
      }
      Object.assign(series, {
        applyOptions: () => undefined,
        createPriceLine: ({ price }: { price: number }) => series.priceLines.push(price),
        attachPrimitive: (primitive: unknown) => series.primitives.push(primitive),
        detachPrimitive: (primitive: unknown) => series.primitives.splice(series.primitives.indexOf(primitive), 1),
      })
      created.push(series)
      return series
    },
    removeSeries: (series: Series) => removed.push(series),
    panes: () => Array.from({ length: 12 }, (_, index) => ({
      setStretchFactor: (factor: number) => stretch.set(index, factor),
    })),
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

const off: IndicatorSettings = defaultSettings()

function day(index: number, close: number, status: Bar['status'] = 'FINAL'): Bar {
  const date = new Date(Date.UTC(2026, 0, 1 + index)).toISOString().slice(0, 10)
  return { startDate: date, endDate: date, open: close, high: close + 1, low: close - 1, close, volume: 10, status }
}

const bars = Array.from({ length: 40 }, (_, index) => day(index, 100 + (index % 7) * 2 + index))
const indicatorSeries = () => created.filter(series => !removed.includes(series) && series.options.lineWidth === 1)

afterEach(() => {
  created.length = 0
  removed.length = 0
  stretch.clear()
})
const live = () => created.filter(series => !removed.includes(series))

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

  it('거래량 이동평균은 거래량 축에 겹치고 SAR은 선 없이 점으로만 그린다', async () => {
    const wrapper = mount(StockDetailChart, { props: { bars, mode: 'candles', indicators: { ...off, volumeMa: true, sar: true } } })
    try {
      const [sar, volume5, volume20] = indicatorSeries()
      expect(sar!.pane).toBe(0)
      expect(sar!.options).toMatchObject({ lineVisible: false, pointMarkersVisible: true })
      expect([volume5!.pane, volume20!.pane]).toEqual([1, 1])
      expect(volume5!.options.priceScaleId).toBe('')
      expect(wrapper.emitted('requestHistory')).toBeUndefined()
    } finally {
      wrapper.unmount()
    }
  })

  it('일목 선행스팬은 마지막 봉 뒤 26개 미래 위치까지 그리고 구름을 붙이며 가격 시리즈는 그대로다', async () => {
    const wrapper = mount(StockDetailChart, { props: { bars, mode: 'candles', interval: 'DAY', indicators: off } })
    try {
      const [candles] = created
      const priceData = candles!.data
      await wrapper.setProps({ indicators: { ...off, ichimoku: true } })

      const byColor = (color: string) => indicatorSeries().find(series => series.options.color === color)!
      const spanA = byColor('#f08a9a')
      const lagging = byColor('#2e9e5b')
      const future = futureTimes(bars[39]!.startDate, 'DAY', 26)
      expect(spanA.data).toHaveLength(bars.length + 26)
      expect(spanA.data.slice(bars.length).map(point => (point as { time: string }).time)).toEqual(future)
      expect(lagging.data).toHaveLength(bars.length)
      expect(lagging.data[0]).toEqual({ time: bars[0]!.startDate, value: bars[26]!.close })
      expect(lagging.data[39]).toEqual({ time: bars[39]!.startDate })
      expect(spanA.primitives).toHaveLength(1)
      expect(candles!.data).toBe(priceData)

      await wrapper.setProps({ indicators: off })
      expect(indicatorSeries()).toEqual([])
    } finally {
      wrapper.unmount()
    }
  })

  it('진행 중 봉이 바뀌면 일목 선은 다시 채우고 나머지 지표는 마지막 점만 갱신한다', async () => {
    const liveBars = [...bars.slice(0, -1), { ...bars[39]!, status: 'IN_PROGRESS' as const }]
    const wrapper = mount(StockDetailChart, {
      props: { bars: liveBars, mode: 'candles', interval: 'DAY', indicators: { ...off, ichimoku: true, obv: true } },
    })
    try {
      const spanA = indicatorSeries().find(series => series.options.color === '#f08a9a')!
      const obv = indicatorSeries().find(series => series.options.color === '#2e9e5b' && series.pane === 2)!
      const fills = spanA.setData.mock.calls.length
      const obvFills = obv.setData.mock.calls.length

      await wrapper.setProps({ bars: [...liveBars.slice(0, -1), { ...liveBars[39]!, close: 300, high: 301 }] })

      expect(spanA.setData.mock.calls.length).toBe(fills + 1)
      expect(spanA.update).not.toHaveBeenCalled()
      expect(obv.setData.mock.calls.length).toBe(obvFills)
      expect(obv.update).toHaveBeenCalledTimes(1)
    } finally {
      wrapper.unmount()
    }
  })

  it('매물대는 가격 시리즈에 붙고 범례에는 보이는 구간 기준으로만, 봉 상세에는 나오지 않는다', async () => {
    const wrapper = mount(StockDetailChart, { props: { bars, mode: 'candles', indicators: { ...off, volumeProfile: true } } })
    try {
      const [candles] = created
      expect(candles!.primitives).toHaveLength(1)
      expect(wrapper.get('[aria-label="보조지표 값"]').text()).toMatch(/매물대\s*보이는 구간 기준/)
      expect(wrapper.get('.inspection').text()).not.toContain('매물대')

      await wrapper.setProps({ mode: 'line' })
      expect(candles!.primitives).toHaveLength(0)
      expect(created[1]!.primitives).toHaveLength(1)
    } finally {
      wrapper.unmount()
    }
  })

  it('보조 패널 9개를 모두 켜면 정해진 순서로 쌓고 패널마다 고정 높이를 주며 가격 영역 비율은 그대로다', async () => {
    const wrapper = mount(StockDetailChart, { props: { bars, mode: 'candles', indicators: off } })
    try {
      const priceFactor = stretch.get(0)
      const base = Number.parseInt((wrapper.get('.canvas').element as HTMLElement).style.height)
      const panels = { ...off, rsi: true, macd: true, stochastic: true, dmi: true, obv: true, cci: true, disparity: true,
        williamsR: true, psychology: true }

      await wrapper.setProps({ indicators: panels })

      const paneOf = (color: string) => indicatorSeries().find(series => series.options.color === color)!.pane
      expect(['#9333ea', '#2563eb', '#e03250', '#2b2f3a', '#2e9e5b', '#b5179e', '#0b7285', '#5c940d', '#e8590c'].map(paneOf))
        .toEqual([2, 3, 4, 5, 6, 7, 8, 9, 10])
      expect([2, 3, 4, 5, 6, 7, 8, 9, 10].map(index => stretch.get(index))).toEqual(Array(9).fill(96))
      expect(stretch.get(0)).toBe(priceFactor)
      expect((wrapper.get('.canvas').element as HTMLElement).style.height).toBe(`${base + 9 * 96}px`)

      await wrapper.setProps({ indicators: { ...off, cci: true } })
      expect(indicatorSeries().map(series => series.pane)).toEqual([2])
      expect((wrapper.get('.canvas').element as HTMLElement).style.height).toBe(`${base + 96}px`)
    } finally {
      wrapper.unmount()
    }
  })

  it('계산용 이전 봉이 충분하면 새 지표도 표시 첫 봉부터 값이 있고 지표를 켜고 꺼도 과거 조회를 요청하지 않는다', async () => {
    const context = Array.from({ length: 130 }, (_, index) => day(index - 130, 90 + (index % 11)))
    const shown = bars.slice(0, 10)
    const fresh = { ...off, volumeMa: true, envelope: true, ichimoku: true, sar: true, stochastic: true, dmi: true, obv: true,
      cci: true, disparity: true, williamsR: true, psychology: true }
    const wrapper = mount(StockDetailChart, { props: { bars: shown, contextBars: context, mode: 'candles', interval: 'DAY', indicators: off } })
    try {
      await wrapper.setProps({ indicators: fresh })

      const lagging = indicatorSeries().find(series => series.options.color === '#2e9e5b' && series.pane === 0)
      for (const series of indicatorSeries()) {
        if (series === lagging) continue
        expect(series.data[0]).toHaveProperty('value')
      }
      await wrapper.setProps({ indicators: off })
      expect(wrapper.emitted('requestHistory')).toBeUndefined()
    } finally {
      wrapper.unmount()
    }
  })

  it('일목을 켠 채 과거 봉이 앞에 붙어도 가격 시리즈는 표시 봉만 담고 미래 위치는 최신 봉 뒤에만 있다', async () => {
    const wrapper = mount(StockDetailChart, { props: { bars: bars.slice(20), mode: 'candles', interval: 'DAY', indicators: { ...off, ichimoku: true } } })
    try {
      await wrapper.setProps({ bars })

      const [candles] = live()
      const spanA = indicatorSeries().find(series => series.options.color === '#f08a9a')!
      expect(candles!.data).toHaveLength(bars.length)
      expect(spanA.data).toHaveLength(bars.length + 26)
      expect((spanA.data[bars.length - 1] as { time: string }).time).toBe(bars[39]!.startDate)
    } finally {
      wrapper.unmount()
    }
  })
})
