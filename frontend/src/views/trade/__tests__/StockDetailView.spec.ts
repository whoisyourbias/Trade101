import { mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { describe, expect, it, vi } from 'vitest'
import { useStockDetailStore } from '@/stores/stockDetail'
import StockDetailView from '../StockDetailView.vue'

vi.mock('vue-router', () => ({ useRoute: () => ({ params: { stockCode: '005930' } }) }))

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
})
