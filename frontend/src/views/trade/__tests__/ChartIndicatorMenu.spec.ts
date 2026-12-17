import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ChartIndicatorMenu from '../ChartIndicatorMenu.vue'
import type { IndicatorSettings } from '@/types/stockDetail'

function settings(): IndicatorSettings {
  return { version: 1, ma: { 5: false, 20: true, 60: false, 120: false }, bollinger: false, rsi: true, macd: false }
}

describe('보조지표 메뉴', () => {
  it('버튼 1회와 항목 1회로 지표를 켜고 켜짐 여부를 aria-checked로 알린다', async () => {
    const wrapper = mount(ChartIndicatorMenu, { props: { settings: settings() }, attachTo: document.body })
    try {
      const button = wrapper.get('button[aria-haspopup="true"]')
      expect(button.text()).toBe('보조지표')
      expect(button.attributes('aria-expanded')).toBe('false')

      await button.trigger('click')
      const items = wrapper.findAll('[role="menuitemcheckbox"]')
      expect(button.attributes('aria-expanded')).toBe('true')
      expect(items.map(item => item.text())).toEqual(['MA5', 'MA20', 'MA60', 'MA120', '볼린저밴드(20, 2)', 'RSI(14)', 'MACD(12, 26, 9)'])
      expect(items.map(item => item.attributes('aria-checked'))).toEqual(['false', 'true', 'false', 'false', 'false', 'true', 'false'])
      expect(document.activeElement).toBe(items[0]!.element)

      await items[0]!.trigger('click')
      await items[4]!.trigger('click')
      expect(wrapper.emitted('toggleMa')).toEqual([[5]])
      expect(wrapper.emitted('toggle')).toEqual([['BOLLINGER']])
    } finally {
      wrapper.unmount()
    }
  })

  it('방향키로 이동하고 Space로 토글하며 Esc로 닫으면 버튼으로 초점을 돌린다', async () => {
    const wrapper = mount(ChartIndicatorMenu, { props: { settings: settings() }, attachTo: document.body })
    try {
      const button = wrapper.get('button[aria-haspopup="true"]')
      await button.trigger('click')
      const menu = wrapper.get('[role="menu"]')
      await menu.trigger('keydown', { key: 'ArrowDown' })
      await menu.trigger('keydown', { key: 'ArrowUp' })
      await menu.trigger('keydown', { key: 'ArrowUp' })
      const items = wrapper.findAll('[role="menuitemcheckbox"]')
      expect(document.activeElement).toBe(items[6]!.element)

      await items[6]!.trigger('keydown', { key: ' ' })
      expect(wrapper.emitted('toggle')).toEqual([['MACD']])

      await menu.trigger('keydown', { key: 'Escape' })
      expect(wrapper.find('[role="menu"]').exists()).toBe(false)
      expect(document.activeElement).toBe(button.element)
    } finally {
      wrapper.unmount()
    }
  })

  it('제공하지 않는 주기에서는 열리지 않고 사유를 보여 준다', async () => {
    const wrapper = mount(ChartIndicatorMenu, { props: { settings: settings(), disabled: true } })
    const button = wrapper.get('button[aria-haspopup="true"]')

    await button.trigger('click')

    expect(button.attributes('aria-disabled')).toBe('true')
    expect(wrapper.find('[role="menu"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('이 주기에서는 보조지표를 제공하지 않습니다')
  })
})
