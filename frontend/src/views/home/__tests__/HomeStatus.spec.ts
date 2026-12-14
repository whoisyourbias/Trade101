import { expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import HomeView from '../HomeView.vue'
vi.mock('@/api/stock', () => ({
  getPopularStocks: async () => ({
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
      },
    ],
  }),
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
      if (status === 'CLOSED') expect(page.get('tbody time').text()).toContain('2026-12-14')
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
