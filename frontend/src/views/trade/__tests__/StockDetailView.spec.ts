import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useStockDetailStore } from '@/stores/stockDetail'
import { useIndicatorSettingsStore } from '@/stores/indicatorSettings'
import StockDetailView from '../StockDetailView.vue'
import { useRoute } from 'vue-router'
import { http } from '@/api/http'
import { resetCsrf } from '@/api/auth'
import { ApiError } from '@/api/errors'
import StockDetailChart from '../StockDetailChart.vue'

vi.mock('vue-router', async () => {
  const { reactive } = await import('vue')
  const route = reactive({ params: { stockCode: '005930' } })
  return { useRoute: () => route }
})

afterEach(() => {
  useRoute().params.stockCode = '005930'
  resetCsrf()
  vi.restoreAllMocks()
})

describe('종목 상세 차트 선택', () => {
  it('여섯 주기를 표시하고 선택된 1초봉을 다시 눌러도 선택을 보내지 않는다', async () => {
    const pinia = createPinia()
    const store = useStockDetailStore(pinia)
    const select = vi.spyOn(store, 'setChoice').mockImplementation(() => undefined)
    const wrapper = mount(StockDetailView, { global: { plugins: [pinia], stubs: { StockDetailChart: true, RouterLink: true } } })
    try {
      const list = wrapper.get('[aria-label="봉 주기"]')
      expect(list.findAll('button').map(button => button.text())).toEqual(['1초봉', '1분봉', '1시간봉', '일봉', '주봉', '월봉'])
      expect(select).toHaveBeenLastCalledWith(expect.objectContaining({ interval: 'DAY', rangeMonths: 1 }))
      await list.get('button').trigger('click')
      expect(select).toHaveBeenLastCalledWith(expect.objectContaining({ interval: 'SECOND' }))
      await list.get('button').trigger('click')
      expect(select).toHaveBeenCalledTimes(2)
    } finally {
      wrapper.unmount()
    }
  })

  it('모양만 바꾸면 현재 선택을 다시 보내지 않고 주기를 바꿔도 모양을 유지한다', async () => {
    const pinia = createPinia()
    const store = useStockDetailStore(pinia)
    const select = vi.spyOn(store, 'setChoice').mockImplementation(() => undefined)
    const wrapper = mount(StockDetailView, { global: { plugins: [pinia], stubs: { StockDetailChart: true, RouterLink: true } } })
    try {
      const mode = wrapper.get('[aria-label="차트 보기"]')
      const line = mode.findAll('button')[1]!
      await line.trigger('click')
      expect(select).toHaveBeenCalledTimes(1)
      await wrapper.get('[aria-label="봉 주기"]').get('button').trigger('click')
      expect(line.attributes('aria-pressed')).toBe('true')
      expect(select).toHaveBeenCalledTimes(2)
      store.subscriptionState = 'CONNECTED'
      await wrapper.vm.$nextTick()
      expect(wrapper.get('header [role="status"]').text()).toBe('실시간')
      expect(select).toHaveBeenCalledTimes(2)
    } finally {
      wrapper.unmount()
    }
  })

  it('1초봉에서는 지표 메뉴를 비활성화하고 구성은 유지해 1분봉으로 돌아오면 다시 그린다', async () => {
    localStorage.clear()
    const pinia = createPinia()
    const store = useStockDetailStore(pinia)
    vi.spyOn(store, 'setChoice').mockImplementation(() => undefined)
    const indicators = useIndicatorSettingsStore(pinia)
    indicators.toggleMa(20)
    const wrapper = mount(StockDetailView, { global: { plugins: [pinia], stubs: { StockDetailChart: true, RouterLink: true } } })
    try {
      const intervals = wrapper.get('[aria-label="봉 주기"]').findAll('button')
      const chart = () => wrapper.getComponent(StockDetailChart)
      expect(chart().props('indicators')).toEqual(indicators.settings)

      await intervals[0]!.trigger('click')

      const menu = wrapper.get('button[aria-haspopup="true"]')
      expect(menu.attributes('aria-disabled')).toBe('true')
      expect(wrapper.text()).toContain('이 주기에서는 보조지표를 제공하지 않습니다')
      expect(chart().props('indicators')).toBeUndefined()
      expect(indicators.settings.ma[20]).toBe(true)

      await intervals[1]!.trigger('click')

      expect(menu.attributes('aria-disabled')).toBeUndefined()
      expect(chart().props('indicators')).toEqual(indicators.settings)
    } finally {
      wrapper.unmount()
    }
  })
})


describe('종목 상세 주문 패널', () => {
  function setup() {
    const pinia = createPinia()
    const store = useStockDetailStore(pinia)
    vi.spyOn(store, 'setChoice').mockImplementation(() => undefined)
    store.quote = {
      stockName: '테스트 종목', currentPrice: 50000, changeAmount: 0,
      changeRatePercent: 0, observedAt: '2026-12-18T01:00:00Z',
    }
    store.quoteState = 'READY'
    const wrapper = mount(StockDetailView, { global: { plugins: [pinia], stubs: { StockDetailChart: true, RouterLink: true } } })
    const getButton = (text: string) => {
      const found = wrapper.findAll('button').find(button => button.text() === text)
      if (!found) throw new Error('버튼을 찾을 수 없습니다: ' + text)
      return found
    }
    const orderPanel = () => wrapper.get('[aria-label="주문 패널"]')
    return { store, wrapper, getButton, orderPanel }
  }

  it('현재 종목 매수 패널에서 차트를 유지하고 닫고 다시 열면 입력값을 초기화한다', async () => {
    const { wrapper, getButton, orderPanel } = setup()
    await getButton('매수').trigger('click')
    expect(orderPanel().text()).toContain('005930')
    expect(orderPanel().text()).toContain('매수 주문')
    expect(wrapper.find('[aria-label="가격 차트"]').exists()).toBe(true)
    await orderPanel().get('input').setValue('3')
    await getButton('닫기').trigger('click')
    await getButton('매도').trigger('click')
    expect(orderPanel().text()).toContain('매도 주문')
    expect(orderPanel().get('input').element.value).toBe('')
    wrapper.unmount()
  })

  it('SSE 현재가 갱신에도 입력값과 확인 조건을 유지한다', async () => {
    const { store, wrapper, getButton, orderPanel } = setup()
    await getButton('매수').trigger('click')
    await orderPanel().findAll('input')[0]!.setValue('3')
    await orderPanel().findAll('input')[1]!.setValue('50000')
    store.quote = { ...store.quote!, currentPrice: 51000 }
    await wrapper.vm.$nextTick()
    expect(orderPanel().findAll('input').map(input => input.element.value)).toEqual(['3', '50000'])
    await orderPanel().get('form').trigger('submit')
    store.quote = { ...store.quote!, currentPrice: 52000 }
    await wrapper.vm.$nextTick()
    expect(orderPanel().text()).toContain('50,000원')
    expect(orderPanel().text()).toContain('3주')
    wrapper.unmount()
  })

  it('이전 주문 응답이 늦게 도착해도 새 종목 주문에 반영하지 않는다', async () => {
    const { wrapper, getButton, orderPanel } = setup()
    vi.spyOn(http, 'get').mockResolvedValue({ data: { success: true, data: { token: 'csrf', headerName: 'X-CSRF-TOKEN' } } })
    let resolve!: (result: unknown) => void
    const post = vi.spyOn(http, 'post').mockReturnValue(new Promise(done => { resolve = done }))
    await getButton('매수').trigger('click')
    await orderPanel().findAll('input')[0]!.setValue('3')
    await orderPanel().findAll('input')[1]!.setValue('50000')
    await orderPanel().get('form').trigger('submit')
    await getButton('최종 제출').trigger('click')
    await flushPromises()
    expect(getButton('매수').element.disabled).toBe(true)
    expect(getButton('매도').element.disabled).toBe(true)
    expect(post).toHaveBeenCalledTimes(1)
    useRoute().params.stockCode = '0015G0'
    await wrapper.vm.$nextTick()
    await getButton('매도').trigger('click')
    expect(orderPanel().text()).toContain('0015G0')
    expect(orderPanel().text()).toContain('매도 주문')
    resolve({ status: 200, data: { success: true, data: { status: 'ACCEPTED', orderNumber: '0000123' } } })
    await flushPromises()
    expect(orderPanel().text()).not.toContain('0000123')
    expect(orderPanel().get('input').element.value).toBe('')
    expect(post).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('미확인 패널을 닫으면 새 주문은 최종 제출 시에만 새 키로 전송한다', async () => {
    const { wrapper, getButton, orderPanel } = setup()
    vi.spyOn(http, 'get').mockResolvedValue({ data: { success: true, data: { token: 'csrf', headerName: 'X-CSRF-TOKEN' } } })
    const post = vi.spyOn(http, 'post').mockRejectedValue(new ApiError('NETWORK_ERROR', '통신 오류'))
    const uuid = vi.spyOn(crypto, 'randomUUID')
    async function enter() {
      await orderPanel().findAll('input')[0]!.setValue('3')
      await orderPanel().findAll('input')[1]!.setValue('50000')
      await orderPanel().get('form').trigger('submit')
    }
    await getButton('매수').trigger('click')
    await enter()
    await getButton('최종 제출').trigger('click')
    await flushPromises()
    await getButton('닫기').trigger('click')
    await getButton('매수').trigger('click')
    await enter()
    expect(post).toHaveBeenCalledTimes(1)
    expect(uuid).toHaveBeenCalledTimes(1)
    await getButton('최종 제출').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledTimes(2)
    expect(post.mock.calls[0]?.[2]?.headers?.['Idempotency-Key']).not.toBe(post.mock.calls[1]?.[2]?.headers?.['Idempotency-Key'])
    wrapper.unmount()
  })

  it.each(['ACCESS_LOST', 'NOT_FOUND'] as const)('%s 상세에서는 주문 패널을 열 수 없다', async state => {
    const { store, wrapper, getButton } = setup()
    await getButton('매수').trigger('click')
    store.chartState = state
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[aria-label="주문 패널"]').exists()).toBe(false)
    expect(wrapper.find('[aria-label="주문 방향"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('종목코드가 잘못된 상세에서는 주문 패널을 열 수 없다', async () => {
    const { wrapper } = setup()
    useRoute().params.stockCode = '0015g0'
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[aria-label="주문 방향"]').exists()).toBe(false)
    wrapper.unmount()
  })
})
