import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import StockSearchBox from '../StockSearchBox.vue'
import { searchStocks } from '@/api/stock'
import { ApiError } from '@/api/errors'
import type { StockSearchItem } from '@/types/stock'

const push = vi.fn<(to: unknown) => Promise<void>>()
vi.mock('vue-router', () => ({ useRouter: () => ({ push }) }))
vi.mock('@/api/stock', () => ({ searchStocks: vi.fn<typeof searchStocks>() }))

const samsung: StockSearchItem = { stockCode: '005930', stockName: '삼성전자', market: 'KOSPI' }
const green: StockSearchItem = { stockCode: '0015G0', stockName: '그린광학', market: 'KOSDAQ' }

async function typeQuery(wrapper: ReturnType<typeof mount>, value: string) {
  const input = wrapper.get('input')
  await input.trigger('focus')
  await input.setValue(value)
  await vi.advanceTimersByTimeAsync(250)
  await flushPromises()
}

describe('StockSearchBox', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.mocked(searchStocks).mockReset()
    push.mockReset()
  })
  afterEach(() => vi.useRealTimers())

  it('입력이 멈춘 뒤 앞뒤 공백을 뺀 검색어로 한 번만 검색해 결과를 보여준다', async () => {
    vi.mocked(searchStocks).mockResolvedValue({ items: [samsung, green] })
    const wrapper = mount(StockSearchBox)
    const input = wrapper.get('input')
    await input.trigger('focus')
    await input.setValue('삼')
    await vi.advanceTimersByTimeAsync(100)
    await input.setValue('  삼성 ')
    await vi.advanceTimersByTimeAsync(250)
    await flushPromises()

    expect(searchStocks).toHaveBeenCalledTimes(1)
    expect(vi.mocked(searchStocks).mock.calls[0]![0]).toBe('삼성')
    expect(wrapper.findAll('[role="option"]').map((option) => option.text())).toEqual([
      '삼성전자005930코스피',
      '그린광학0015G0코스닥',
    ])
    expect(input.attributes('aria-expanded')).toBe('true')
  })

  it('공백만 입력하면 검색하지 않고 결과 창을 닫는다', async () => {
    const wrapper = mount(StockSearchBox)
    await typeQuery(wrapper, '   ')
    expect(searchStocks).not.toHaveBeenCalled()
    expect(wrapper.find('.panel').exists()).toBe(false)
  })

  it('일치하는 종목이 없으면 빈 결과 안내를 보여준다', async () => {
    vi.mocked(searchStocks).mockResolvedValue({ items: [] })
    const wrapper = mount(StockSearchBox)
    await typeQuery(wrapper, '없는종목')
    expect(wrapper.get('.panel').text()).toBe('일치하는 종목이 없습니다.')
  })

  it('목록 준비 중 오류는 서버 메시지를 보여준다', async () => {
    vi.mocked(searchStocks).mockRejectedValue(
      new ApiError('STOCK_SEARCH_NOT_READY', '종목 목록을 준비하고 있습니다.', 503),
    )
    const wrapper = mount(StockSearchBox)
    await typeQuery(wrapper, '삼성')
    expect(wrapper.get('[role="alert"]').text()).toBe('종목 목록을 준비하고 있습니다.')
  })

  it('늦게 도착한 이전 검색 결과로 최신 결과를 덮어쓰지 않는다', async () => {
    let resolveFirst: (value: { items: StockSearchItem[] }) => void = () => undefined
    vi.mocked(searchStocks)
      .mockImplementationOnce(() => new Promise((resolve) => (resolveFirst = resolve)))
      .mockResolvedValueOnce({ items: [green] })
    const wrapper = mount(StockSearchBox)
    await typeQuery(wrapper, '삼성')
    await typeQuery(wrapper, '그린')
    resolveFirst({ items: [samsung] })
    await flushPromises()

    expect(vi.mocked(searchStocks).mock.calls[0]![1]!.aborted).toBe(true)
    expect(wrapper.findAll('[role="option"]').map((option) => option.text())).toEqual([
      '그린광학0015G0코스닥',
    ])
  })

  it('방향키와 Enter로 고른 종목의 상세 화면으로 이동하고 입력을 비운다', async () => {
    vi.mocked(searchStocks).mockResolvedValue({ items: [samsung, green] })
    const wrapper = mount(StockSearchBox)
    await typeQuery(wrapper, '광')
    const input = wrapper.get('input')
    await input.trigger('keydown', { key: 'ArrowDown' })
    expect(input.attributes('aria-activedescendant')).toBe('stock-search-option-1')
    await input.trigger('keydown', { key: 'Enter' })

    expect(push).toHaveBeenCalledWith({ name: 'stock-detail', params: { stockCode: '0015G0' } })
    expect((input.element as HTMLInputElement).value).toBe('')
    expect(wrapper.find('.panel').exists()).toBe(false)
  })

  it('결과를 누르면 해당 종목 상세 화면으로 이동한다', async () => {
    vi.mocked(searchStocks).mockResolvedValue({ items: [samsung] })
    const wrapper = mount(StockSearchBox)
    await typeQuery(wrapper, '005930')
    await wrapper.get('[role="option"]').trigger('mousedown')
    expect(push).toHaveBeenCalledWith({ name: 'stock-detail', params: { stockCode: '005930' } })
  })

  it('Esc를 누르면 결과 창을 닫는다', async () => {
    vi.mocked(searchStocks).mockResolvedValue({ items: [samsung] })
    const wrapper = mount(StockSearchBox)
    await typeQuery(wrapper, '삼성')
    await wrapper.get('input').trigger('keydown', { key: 'Escape' })
    expect(wrapper.find('.panel').exists()).toBe(false)
  })
})
