import { describe, it, expect, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import HomeView from '../HomeView.vue'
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
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('순위를 불러오지 못했습니다')
    expect(wrapper.find('table').exists()).toBe(false)
    await wrapper.get('button').trigger('click')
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

    await wrapper.get('button').trigger('click')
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
    expect(row.findAll('td').slice(1, 5).map((cell) => cell.text())).toEqual([
      '—',
      '70,000원',
      '0원',
      '—',
    ])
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
