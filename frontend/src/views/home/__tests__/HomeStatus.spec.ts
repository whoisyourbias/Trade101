import { expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { getPopularStocks } from '@/api/stock'
import HomeView from '../HomeView.vue'
vi.mock('@/api/stock', () => ({
  getPopularStocks: vi.fn<typeof getPopularStocks>(
    async (): ReturnType<typeof getPopularStocks> => ({
      rankingStatus: 'FRESH',
      rankedAt: '2026-12-14T06:00:00Z',
      items: [
        {
          stockCode: '005930',
          stockName: '삼성전자',
          rank: 1,
          currentPrice: 71000,
          changeAmount: 0,
          changeRatePercent: 0,
          quoteCheckedAt: '2026-12-14T06:00:01Z',
          referencePrice: null,
          baseChangeRatePercent: null,
          previousBaseChangeRatePercent: null,
          referenceAt: null,
          quoteStatus: 'AVAILABLE',
        },
      ],
    }),
  ),
}))
it('장 마감 날짜와 지연을 표시하고 중단 후 다시 시도하면 이전 연결 상태를 버린다', async () => {
  class Stream extends EventTarget {
    onopen?: () => void
    static all: Stream[] = []
    close = vi.fn<() => void>()
    constructor() {
      super()
      Stream.all.push(this)
    }
    send(name: string, data: object) {
      this.dispatchEvent(new MessageEvent(name, { data: JSON.stringify(data) }))
    }
  }
  vi.stubGlobal('EventSource', Stream)
  const page = mount(HomeView)
  try {
    await flushPromises()
    const first = Stream.all[0]!
    first.send('market-status', { session: 'KRX_REGULAR', status: 'CLOSED' })
    first.send('subscription-delay', { stockCodes: ['005930'] })
    first.send('realtime-status', { status: 'UNAVAILABLE' })
    await flushPromises()
    expect(page.text()).toContain('장 마감')
    expect(page.get('tbody time').text()).toContain('2026-12-14')
    const at = page.get('tbody time').attributes('datetime')
    for (const [status, asOf] of [
      ['CLOSED', '2026-12-15T08:59:59+09:00'],
      ['OPEN', '2026-12-15T09:00:00+09:00'],
    ]) {
      first.send('market-status', { session: 'KRX_REGULAR', status, asOf })
      await flushPromises()
      expect(page.text()).toContain(status === 'OPEN' ? '정규장' : '장 마감')
      expect(page.text()).toContain('71,000원')
      expect(page.get('tbody time').attributes('datetime')).toBe(at)
      expect(page.get('tbody time').text().includes('2026-12-14')).toBe(status === 'CLOSED')
    }
    expect(page.text()).toContain('갱신 지연')
    const retry = page.get('.retry-stream')
    await Promise.all([retry.trigger('click'), retry.trigger('click')])
    expect(first.close).toHaveBeenCalledOnce()
    expect(Stream.all).toHaveLength(2)
    Stream.all[1]!.onopen?.()
    await flushPromises()
    expect(page.text()).not.toContain('연결됨')
    Stream.all[1]!.send('realtime-status', { status: 'READY' })
    first.send('realtime-status', { status: 'RECOVERING' })
    await flushPromises()
    expect(page.text()).toContain('연결됨')
  } finally {
    page.unmount()
    vi.unstubAllGlobals()
  }
})

it('복구 취소 후 빈 순위를 조회하고 재승인 뒤 목록 갱신을 재개한다', async () => {
  vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
  class Feed extends EventTarget {
    static OPEN = 1
    static current: Feed
    readyState = 1
    close = vi.fn<() => void>()
    constructor() {
      super()
      Feed.current = this
    }
    async status(status: string) {
      this.dispatchEvent(new MessageEvent('realtime-status', { data: JSON.stringify({ status }) }))
      await flushPromises()
    }
  }
  vi.stubGlobal('EventSource', Feed)
  const api = vi.mocked(getPopularStocks)
  api.mockClear()
  const page = mount(HomeView)
  try {
    await flushPromises()
    const feed = Feed.current
    await feed.status('RECOVERING')
    expect(page.text()).toContain('자동 재연결')
    await feed.status('IDLE')
    expect(page.text()).toContain('구독 대기')
    expect(page.text()).not.toContain('자동 재연결')
    api.mockResolvedValueOnce({
      rankingStatus: 'FRESH',
      rankedAt: '2026-12-14T06:00:30Z',
      items: [],
    })
    await vi.advanceTimersByTimeAsync(30000)
    expect(page.text()).not.toContain('삼성전자')
    expect(page.text()).toContain('표시할 인기 종목이 없습니다')
    await feed.status('CONNECTING')
    expect(page.text()).not.toContain('연결됨')
    await vi.advanceTimersByTimeAsync(30000)
    expect(api).toHaveBeenCalledTimes(2)
    await feed.status('READY')
    await vi.advanceTimersByTimeAsync(30000)
    expect(page.text()).toContain('삼성전자')
    expect(page.text()).toContain('연결됨')
  } finally {
    page.unmount()
    vi.useRealTimers()
    vi.unstubAllGlobals()
  }
})
