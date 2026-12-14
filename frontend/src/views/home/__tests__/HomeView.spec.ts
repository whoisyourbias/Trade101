import { describe, it, expect, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import HomeView from '../HomeView.vue'
import router from '@/router'
import { getPopularStocks } from '@/api/stock'
import { ApiError } from '@/api/errors'
import type { PopularStock, PopularStockSnapshot } from '@/types/stock'

vi.mock('@/api/stock', () => ({ getPopularStocks: vi.fn<typeof getPopularStocks>() }))

const stock: PopularStock = {
  stockCode: '005930',
  stockName: '삼성전자',
  rank: 1,
  referencePrice: 70000,
  baseChangeRatePercent: 0,
  previousBaseChangeRatePercent: -0.25,
  referenceAt: '2026-12-06T10:00:00',
  currentPrice: 71000,
  changeAmount: 0,
  changeRatePercent: -0.25,
  quoteCheckedAt: '2026-12-06T01:00:02Z',
  quoteStatus: 'AVAILABLE',
}

const rankedAt = '2026-12-06T01:00:01Z'
const freshRanking = { rankedAt, rankingStatus: 'FRESH' } satisfies Omit<
  PopularStockSnapshot,
  'items'
>

describe('HomeView', () => {
  beforeEach(() => vi.mocked(getPopularStocks).mockReset())

  it('등락 집계에서 미확인 시세를 보합과 구분하고 상세 열을 전환한다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({
      ...freshRanking,
      items: [0, 1, -2, null, 3].map((changeAmount, index) => ({
        ...stock,
        stockCode: String(5930 + index).padStart(6, '0'),
        changeAmount,
      })),
    })
    const wrapper = mount(HomeView)
    await flushPromises()
    expect(wrapper.findAll('.legend span').map((item) => item.text())).toEqual([
      '상승 2',
      '보합 1',
      '하락 1',
      '미확인 1',
    ])
    const toggle = wrapper.get('.summary button')
    expect(toggle.attributes('aria-pressed')).toBe('false')
    await toggle.trigger('click')
    expect(wrapper.get('section').classes()).toContain('expanded')
    expect(getPopularStocks).toHaveBeenCalledTimes(1)
  })

  it('비로그인 홈에서 스냅샷을 불러와 상위 20개와 확인 시각을 보여 준다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({
      ...freshRanking,
      items: Array.from({ length: 20 }, (_, index) => ({
        ...stock,
        stockCode: String(5930 + index).padStart(6, '0'),
        rank: index + 1,
      })),
    })
    const wrapper = mount(HomeView)
    expect(wrapper.text()).toContain('불러오는 중')
    await flushPromises()
    const rows = wrapper.findAll('tbody tr')
    expect(rows).toHaveLength(20)
    expect(rows.map((row) => row.get('td').text())).toEqual(
      Array.from({ length: 20 }, (_, index) => String(index + 1)),
    )
    expect(rows[0]?.text()).toContain('005930')
    expect(
      wrapper
        .findAll('th[scope="col"]')
        .map((cell) => cell.text())
        .slice(2, 4),
    ).toEqual(['현재가', '과거가 (개발용)'])
    expect(rows[0]?.findAll('td')[1]?.text()).toBe('71,000원')
    expect(rows[0]?.findAll('td')[2]?.text()).toBe('70,000원')
    expect(rows[0]?.findAll('td')[3]?.text()).toBe('0원')
    expect(rows[0]?.text()).toContain('-0.25%')
    expect(rows[0]?.get('time[datetime="2026-12-06T01:00:02Z"]').text()).toContain('10:00:02')
  })

  it('인기 종목의 종목코드를 보존하는 상세 링크를 제공한다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({
      ...freshRanking,
      items: [stock, { ...stock, rank: 2, stockCode: '000660', stockName: 'SK하이닉스' }],
    })
    const wrapper = mount(HomeView, { global: { plugins: [router] } })
    await flushPromises()
    expect(wrapper.get('a[href="/stocks/005930"]').text()).toBe('삼성전자')
    expect(wrapper.get('a[href="/stocks/000660"]').text()).toBe('SK하이닉스')
  })

  it('순위가 없으면 빈 상태를 보여 준다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({ ...freshRanking, items: [] })
    const wrapper = mount(HomeView)
    await flushPromises()
    expect(wrapper.text()).toContain('표시할 인기 종목이 없습니다')
    expect(wrapper.find('table').exists()).toBe(false)
  })

  it('준비 중과 순위 실패를 구분하고 재시도에서 회복한다', async () => {
    vi.mocked(getPopularStocks)
      .mockRejectedValueOnce(new ApiError('POPULAR_RANKING_NOT_READY', '준비 중', 503))
      .mockRejectedValueOnce(new ApiError('POPULAR_RANKING_UNAVAILABLE', '실패', 503))
      .mockResolvedValueOnce({ ...freshRanking, items: [stock] })
    const wrapper = mount(HomeView)
    await flushPromises()
    expect(wrapper.text()).toContain('인기 종목을 준비하고 있습니다')
    await wrapper.get('.empty button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('순위를 불러오지 못했습니다')
    expect(wrapper.find('table').exists()).toBe(false)
    await wrapper.get('.empty button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('삼성전자')
  })

  it('API 오류의 원문과 자격증명은 홈에 표시하지 않는다', async () => {
    const sensitive = 'mock-app-key mock-secret-key mock-token'
    vi.mocked(getPopularStocks).mockRejectedValueOnce(
      new ApiError('POPULAR_RANKING_UNAVAILABLE', sensitive, 503),
    )
    const wrapper = mount(HomeView)
    await flushPromises()

    expect(wrapper.text()).toContain('순위를 불러오지 못했습니다')
    expect(wrapper.html()).not.toMatch(/mock-app-key|mock-secret-key|mock-token/)
  })

  it('갱신 실패 시 마지막 순위와 확인 시각을 보여 주고 다시 조회할 수 있다', async () => {
    vi.mocked(getPopularStocks)
      .mockResolvedValueOnce({ rankedAt, rankingStatus: 'STALE', items: [stock] })
      .mockResolvedValueOnce({ ...freshRanking, items: [stock] })
    const wrapper = mount(HomeView)
    await flushPromises()

    expect(wrapper.get('tbody tr').text()).toContain('삼성전자')
    expect(wrapper.get(`time[datetime="${rankedAt}"]`).text()).toContain('10:00:01')
    expect(wrapper.get('[role="status"]').text()).toContain('순위 갱신에 실패했습니다')

    await wrapper.get('.empty button').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
  })

  it('시세 갱신 실패 시 이전 가격과 확인 시각을 그대로 보여 준다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({
      ...freshRanking,
      items: [{ ...stock, quoteStatus: 'STALE' }],
    })
    const wrapper = mount(HomeView)
    await flushPromises()
    const row = wrapper.get('tbody tr')
    expect(row.findAll('td')[1]?.text()).toBe('71,000원')
    expect(row.get('time[datetime="2026-12-06T01:00:02Z"]').text()).toContain('10:00:02')
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
  })

  it('부분 시세는 같은 응답에서 확인한 0과 확인 시각을 표시한다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({
      ...freshRanking,
      items: [{ ...stock, currentPrice: null, changeRatePercent: null, quoteStatus: 'PARTIAL' }],
    })
    const wrapper = mount(HomeView)
    await flushPromises()

    const row = wrapper.get('tbody tr')
    expect(
      row
        .findAll('td')
        .slice(1, 5)
        .map((cell) => cell.text()),
    ).toEqual(['—', '70,000원', '0원', '—'])
    expect(row.get('time[datetime="2026-12-06T01:00:02Z"]').text()).toContain('10:00:02')
  })

  it('기준 시점 항목이 누락돼도 종목과 순위를 표시한다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({
      ...freshRanking,
      items: [
        {
          ...stock,
          referencePrice: null,
          baseChangeRatePercent: null,
          previousBaseChangeRatePercent: null,
          referenceAt: null,
          currentPrice: null,
          changeAmount: null,
          changeRatePercent: null,
          quoteCheckedAt: null,
          quoteStatus: 'MISSING',
        },
      ],
    })
    const wrapper = mount(HomeView)
    await flushPromises()
    const row = wrapper.get('tbody tr')
    expect(row.text()).toContain('삼성전자')
    expect(row.findAll('td').map((cell) => cell.text())).toEqual([
      '1',
      '—',
      '—',
      '—',
      '—',
      '—',
      '—',
    ])
  })
})

it('공용 스트림 단절 중 마지막 시세를 유지하고 재접속하면 최신값만 반영한 뒤 이탈 시 닫는다', async () => {
  const close = vi.fn<() => void>()
  const stream = Object.assign(new EventTarget(), { close, onerror: () => {}, onopen: () => {} })
  const open = vi.fn<() => typeof stream>(function () {
    return stream
  })
  vi.stubGlobal('EventSource', open)
  try {
    vi.mocked(getPopularStocks).mockResolvedValue({ ...freshRanking, items: [{ ...stock }] })
    const wrapper = mount(HomeView)
    await flushPromises()
    expect(open).toHaveBeenCalledWith('/api/sse/public')
    const trade = (price: number, seconds: number, code = '005930') =>
      stream.dispatchEvent(
        new MessageEvent('stock-trade', {
          data: JSON.stringify({
            stockCode: code,
            currentPrice: price,
            changeAmount: price - 71000,
            changeRatePercent: 1.41,
            observedAt: '2026-12-06T01:00:0' + seconds + 'Z',
          }),
        }),
      )
    trade(72000, 3)
    stream.onerror()
    await flushPromises()
    expect(wrapper.text()).toContain('재연결 중')
    expect(wrapper.text()).toContain('72,000원')
    expect(wrapper.text()).toContain('+1,000원')
    expect(wrapper.text()).toContain('+1.41%')
    expect(wrapper.text()).toContain('10:00:03')
    stream.onopen()
    trade(73000, 5)
    trade(72000, 4)
    trade(74000, 6, '000660')
    await flushPromises()
    expect(wrapper.text()).toContain('73,000원')
    expect(wrapper.text()).toContain('10:00:05')
    wrapper.unmount()
    expect(close).toHaveBeenCalledOnce()
  } finally {
    vi.unstubAllGlobals()
  }
})

it('순위 변경 시 최신 체결을 유지하며 새 종목을 연결 교체 없이 반영한다', async () => {
  vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'setTimeout', 'clearTimeout'] })
  class Stream extends EventTarget {
    static OPEN = 1
    static instances: Stream[] = []
    readyState = 1
    close = vi.fn<() => void>()
    constructor() {
      super()
      Stream.instances.push(this)
    }
  }
  vi.stubGlobal('EventSource', Stream)
  try {
    vi.mocked(getPopularStocks)
      .mockReset()
      .mockResolvedValueOnce({ ...freshRanking, items: [{ ...stock }] })
      .mockResolvedValueOnce({
        ...freshRanking,
        items: [{ ...stock }, { ...stock, stockCode: '000660', stockName: 'SK하이닉스', rank: 2 }],
      })
    const wrapper = mount(HomeView)
    await flushPromises()
    const first = Stream.instances[0]!
    first.dispatchEvent(
      new MessageEvent('stock-trade', {
        data: JSON.stringify({ ...stock, currentPrice: 75000, observedAt: '2026-12-06T01:00:12Z' }),
      }),
    )
    await vi.advanceTimersByTimeAsync(30000)
    expect(wrapper.text()).toContain('75,000원')
    expect(wrapper.text()).toContain('SK하이닉스')
    const tick = async (price: number, time: string) => {
      first.dispatchEvent(
        new MessageEvent('stock-trade', {
          data: JSON.stringify({
            ...stock,
            currentPrice: price,
            observedAt: '2026-12-06T01:00:13.' + time + 'Z',
          }),
        }),
      )
      await wrapper.vm.$nextTick()
    }
    await tick(76000, '123456')
    const cell = wrapper.get('td.price')
    expect(cell.classes()).toContain('flash-up')
    await tick(72000, '123455')
    expect(cell.text()).toBe('76,000원')
    await vi.advanceTimersByTimeAsync(200)
    await tick(74000, '123456')
    expect(cell.classes()).toContain('flash-down')
    await vi.advanceTimersByTimeAsync(499)
    await tick(74000, '123457')
    expect(cell.classes()).toContain('flash-down')
    await vi.advanceTimersByTimeAsync(1)
    expect(cell.classes()).not.toContain('flash-down')
    expect(first.close).not.toHaveBeenCalled()
    expect(Stream.instances).toHaveLength(1)
    wrapper.unmount()
    expect(vi.getTimerCount()).toBe(0)
  } finally {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  }
})

describe('순위 요청 수명', () => {
  class Feed extends EventTarget {
    static OPEN = 1
    static current: Feed
    readyState = 1
    close = vi.fn<() => void>()
    constructor() {
      super()
      Feed.current = this
    }
    send(name: string, data: object) {
      this.dispatchEvent(new MessageEvent(name, { data: JSON.stringify(data) }))
    }
  }
  const original = { ...freshRanking, items: [stock] }
  const replacement = {
    ...freshRanking,
    items: [{ ...stock, stockCode: '000660', stockName: 'SK하이닉스' }],
  }
  const api = vi.mocked(getPopularStocks)
  function delayed() {
    let finish!: (snapshot: PopularStockSnapshot) => void
    api.mockImplementationOnce(
      () =>
        new Promise<PopularStockSnapshot>((resolve) => {
          finish = resolve
        }),
    )
    return (value: PopularStockSnapshot) => finish(value)
  }
  beforeEach(() => {
    api.mockReset()
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'setTimeout', 'clearTimeout'] })
    vi.stubGlobal('EventSource', Feed)
    return () => {
      vi.useRealTimers()
      vi.unstubAllGlobals()
    }
  })
  it('공급 복구 직후 이전 요청이 끝나도 기존 목록을 지키고 다음 주기에 갱신한다', async () => {
    api.mockResolvedValueOnce(original)
    const finish = delayed()
    api.mockResolvedValueOnce(replacement)
    const page = mount(HomeView)
    await flushPromises()
    await vi.advanceTimersByTimeAsync(30000)
    const signal = api.mock.calls[1]![0]
    for (const status of ['RECOVERING', 'READY']) Feed.current.send('realtime-status', { status })
    finish(replacement)
    await flushPromises()
    expect(signal?.aborted).toBe(true)
    expect(page.text()).toContain('삼성전자')
    await vi.advanceTimersByTimeAsync(30000)
    expect(page.text()).toContain('SK하이닉스')
    page.unmount()
  })
  it('조회 중 받은 편입 종목의 체결을 병합하고 이탈 후 요청은 폐기한다', async () => {
    api.mockResolvedValueOnce(original)
    const finish = delayed()
    const late = delayed()
    const page = mount(HomeView)
    await flushPromises()
    await vi.advanceTimersByTimeAsync(30000)
    Feed.current.send('stock-trade', {
      ...stock,
      stockCode: '000660',
      currentPrice: 83000,
      observedAt: '2026-12-06T01:00:33Z',
    })
    finish(replacement)
    await flushPromises()
    expect(page.text()).toContain('83,000원')
    await vi.advanceTimersByTimeAsync(30000)
    const signal = api.mock.calls[2]![0]
    page.unmount()
    late(original)
    await flushPromises()
    expect(signal?.aborted).toBe(true)
    expect(Feed.current.close).toHaveBeenCalledOnce()
    expect(vi.getTimerCount()).toBe(0)
  })
  it('첫값·동일값과 다른 행은 강조하지 않고 바뀐 가격만 500ms 강조한다', async () => {
    api.mockResolvedValueOnce({
      ...freshRanking,
      items: [
        { ...stock, currentPrice: null, quoteCheckedAt: null },
        { ...stock, stockCode: '000660', rank: 2 },
      ],
    })
    const page = mount(HomeView)
    await flushPromises()
    const [first, second] = page.findAll('.price')
    for (const [i, price] of [71000, 72000, 72000, 71000].entries()) {
      Feed.current.send('stock-trade', {
        ...stock,
        currentPrice: price,
        changeAmount: price - 70000,
        observedAt: '2026-12-06T01:00:1' + i + 'Z',
      })
      await flushPromises()
      const expected = ['', 'flash-up', '', 'flash-down'][i]
      expect(first!.classes().filter((c) => c.startsWith('flash-'))).toEqual(
        expected ? [expected] : [],
      )
      expect(second!.classes().join(' ')).not.toContain('flash-')
      await vi.advanceTimersByTimeAsync(499)
      expect(first!.classes().filter((c) => c.startsWith('flash-'))).toEqual(
        expected ? [expected] : [],
      )
      await vi.advanceTimersByTimeAsync(1)
      expect(first!.classes().join(' ')).not.toContain('flash-')
      await vi.advanceTimersByTimeAsync(500)
    }
    page.unmount()
  })
  it('첫 응답이 5초 늦어도 30초와 60초에 조회하고 45초 체결을 바로 표시한다', async () => {
    const finish = delayed()
    api.mockResolvedValue(replacement)
    const page = mount(HomeView)
    await vi.advanceTimersByTimeAsync(5000)
    finish(original)
    await flushPromises()
    await vi.advanceTimersByTimeAsync(25000)
    expect(api).toHaveBeenCalledTimes(2)
    expect(page.text()).toContain('SK하이닉스')
    await vi.advanceTimersByTimeAsync(15000)
    Feed.current.send('stock-trade', {
      ...stock,
      stockCode: '000660',
      currentPrice: 81000,
      observedAt: '2026-12-06T01:00:45Z',
    })
    await flushPromises()
    expect(page.text()).toContain('81,000원')
    expect(api).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(15000)
    expect(api).toHaveBeenCalledTimes(3)
    page.unmount()
  })
})
