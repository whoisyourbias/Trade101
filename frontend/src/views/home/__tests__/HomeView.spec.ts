import { describe, it, expect, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import HomeView from '../HomeView.vue'
import { getPopularStocks } from '@/api/stock'
import { ApiError } from '@/api/errors'
import type { PopularStock } from '@/types/stock'

vi.mock('@/api/stock', () => ({ getPopularStocks: vi.fn<typeof getPopularStocks>() }))

const stock: PopularStock = {
  stockCode: '005930',
  stockName: '삼성전자',
  rank: 1,
  referencePrice: 70000,
  baseChangeRatePercent: 0,
  previousBaseChangeRatePercent: -0.25,
  referenceAt: '2026-12-06T10:00:00',
}

describe('HomeView', () => {
  beforeEach(() => vi.mocked(getPopularStocks).mockReset())

  it('비로그인 홈에서 스냅샷을 불러와 상위 20개와 확인 시각을 보여 준다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({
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
    expect(rows[0]?.findAll('td')[1]?.text()).toBe('—')
    expect(rows[0]?.findAll('td')[2]?.text()).toBe('70,000원')
    expect(rows[0]?.findAll('td')[3]?.text()).toBe('0.00%')
    expect(rows[0]?.text()).toContain('-0.25%')
    expect(rows[0]?.text()).toContain('10:00')
  })

  it('순위가 없으면 빈 상태를 보여 준다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({ items: [] })
    const wrapper = mount(HomeView)
    await flushPromises()
    expect(wrapper.text()).toContain('표시할 인기 종목이 없습니다')
    expect(wrapper.find('table').exists()).toBe(false)
  })

  it('준비 중과 순위 실패를 구분하고 재시도에서 회복한다', async () => {
    vi.mocked(getPopularStocks)
      .mockRejectedValueOnce(new ApiError('POPULAR_RANKING_NOT_READY', '준비 중', 503))
      .mockRejectedValueOnce(new ApiError('POPULAR_RANKING_UNAVAILABLE', '실패', 503))
      .mockResolvedValueOnce({ items: [stock] })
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

  it('기준 시점 항목이 누락돼도 종목과 순위를 표시한다', async () => {
    vi.mocked(getPopularStocks).mockResolvedValue({
      items: [
        {
          ...stock,
          referencePrice: null,
          baseChangeRatePercent: null,
          previousBaseChangeRatePercent: null,
          referenceAt: null,
        },
      ],
    })
    const wrapper = mount(HomeView)
    await flushPromises()
    const row = wrapper.get('tbody tr')
    expect(row.text()).toContain('삼성전자')
    expect(row.findAll('td').map((cell) => cell.text())).toEqual(['1', '—', '—', '—', '—', '—'])
  })
})
