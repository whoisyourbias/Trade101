import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ChartIndicatorMenu from '../ChartIndicatorMenu.vue'
import { defaultSettings } from '@/stores/indicatorSettings'
import type { IndicatorSettings } from '@/types/stockDetail'
import { indicatorGuides } from '@/utils/indicatorGuides'

function settings(): IndicatorSettings {
  return { ...defaultSettings(), ma: { 5: false, 20: true, 60: false, 120: false }, rsi: true, vwap: true }
}

const labels = [
  'MA5', 'MA20', 'MA60', 'MA120', '볼린저밴드(20, 2)', '엔벨로프(20, 6%)', '일목균형표(9, 26, 52)', '파라볼릭 SAR', '매물대',
  'VWAP', '거래량 이동평균(5, 20)', 'RSI(14)', 'MACD(12, 26, 9)', '스토캐스틱 슬로우(5, 3, 3)', 'DMI/ADX(14)', 'OBV',
  'CCI(20)', '이격도(20)', 'Williams %R(14)', '투자심리선(10)',
]

async function opened(props: Record<string, unknown> = {}) {
  const wrapper = mount(ChartIndicatorMenu, { props: { settings: settings(), interval: 'MINUTE', ...props }, attachTo: document.body })
  await wrapper.get('button[aria-haspopup="true"]').trigger('click')
  return wrapper
}

afterEach(() => {
  vi.useRealTimers()
  document.body.innerHTML = ''
})

describe('보조지표 메뉴', () => {
  it('세 묶음으로 20개 항목을 보여 주고 버튼 1회와 항목 1회로 지표를 켠다', async () => {
    const wrapper = await opened()
    const button = wrapper.get('button[aria-haspopup="true"]')
    const items = wrapper.findAll('[role="menuitemcheckbox"]')

    expect(button.attributes('aria-expanded')).toBe('true')
    expect(wrapper.findAll('[role="group"]').map(group => wrapper.get(`#${group.attributes('aria-labelledby')}`).text()))
      .toEqual(['가격 위', '거래량', '보조 패널'])
    expect(items.map(item => item.get('.label').text())).toEqual(labels)
    expect(items[1]!.attributes('aria-checked')).toBe('true')
    expect(document.activeElement).toBe(items[0]!.element)

    await items[0]!.trigger('click')
    await items[16]!.trigger('click')
    expect(wrapper.emitted('toggleMa')).toEqual([[5]])
    expect(wrapper.emitted('toggle')).toEqual([['CCI']])
  })

  it('방향키는 묶음을 넘어 순환하고 Space로 토글하며 Esc로 닫으면 버튼으로 초점을 돌린다', async () => {
    const wrapper = await opened()
    const menu = wrapper.get('[role="menu"]')
    const items = wrapper.findAll('[role="menuitemcheckbox"]')

    await menu.trigger('keydown', { key: 'ArrowUp' })
    expect(document.activeElement).toBe(items[19]!.element)
    await menu.trigger('keydown', { key: 'ArrowDown' })
    expect(document.activeElement).toBe(items[0]!.element)
    await menu.trigger('keydown', { key: 'End' })
    await items[19]!.trigger('keydown', { key: ' ' })
    expect(wrapper.emitted('toggle')).toEqual([['PSYCHOLOGY']])

    await menu.trigger('keydown', { key: 'Escape' })
    expect(wrapper.find('[role="menu"]').exists()).toBe(false)
    expect(document.activeElement).toBe(wrapper.get('button[aria-haspopup="true"]').element)
  })

  it('제공하지 않는 주기에서는 열리지 않고 사유를 보여 준다', async () => {
    const wrapper = mount(ChartIndicatorMenu, { props: { settings: settings(), disabled: true } })
    const button = wrapper.get('button[aria-haspopup="true"]')

    await button.trigger('click')

    expect(button.attributes('aria-disabled')).toBe('true')
    expect(wrapper.find('[role="menu"]').exists()).toBe(false)
    expect(wrapper.find('.help-mark').exists()).toBe(false)
    expect(wrapper.text()).toContain('이 주기에서는 보조지표를 제공하지 않습니다')
  })

  it('일봉에서는 VWAP를 사유와 함께 비활성으로 두고 켜짐 표시는 유지하며 1분봉에서는 토글한다', async () => {
    const daily = await opened({ interval: 'DAY' })
    const vwap = daily.get('[data-item="vwap"]')

    expect(vwap.attributes('aria-disabled')).toBe('true')
    expect(vwap.attributes('aria-checked')).toBe('true')
    expect(vwap.text()).toContain('1분·1시간봉에서만 제공합니다')
    expect(vwap.attributes('aria-describedby')).toBe('indicator-reason-vwap indicator-help-vwap')
    await vwap.trigger('click')
    await vwap.trigger('keydown', { key: 'Enter' })
    expect(daily.emitted('toggle')).toBeUndefined()
    daily.unmount()

    const minute = await opened({ interval: 'MINUTE' })
    expect(minute.get('[data-item="vwap"]').attributes('aria-disabled')).toBeUndefined()
    await minute.get('[data-item="vwap"]').trigger('click')
    expect(minute.emitted('toggle')).toEqual([['VWAP']])
  })
})

describe('지표 설명 도움말', () => {
  it('모든 항목이 설명을 aria-describedby로 연결하고 닫혀 있어도 낭독용 설명을 둔다', async () => {
    const wrapper = await opened()

    for (const item of wrapper.findAll('[role="menuitemcheckbox"]')) {
      const id = item.attributes('aria-describedby')!.split(' ').pop()!
      const tooltip = wrapper.get(`#${id}`)
      expect(tooltip.attributes('role')).toBe('tooltip')
      expect(tooltip.classes()).not.toContain('open')
    }
    expect(wrapper.get('#indicator-help-rsi').text()).toContain(indicatorGuides.RSI.summary)
    expect(wrapper.get('#indicator-help-ma60').text()).toContain(indicatorGuides.MA.howToRead)
  })

  it('초점 항목에서 ? 키로 열고 닫으며 열린 설명은 Esc가 먼저 닫고 메뉴는 남는다', async () => {
    const wrapper = await opened()
    const menu = wrapper.get('[role="menu"]')
    await menu.trigger('keydown', { key: 'End' })

    await menu.trigger('keydown', { key: '?' })
    expect(wrapper.get('#indicator-help-psychology').classes()).toContain('open')
    await menu.trigger('keydown', { key: '?' })
    expect(wrapper.get('#indicator-help-psychology').classes()).not.toContain('open')

    await menu.trigger('keydown', { key: '?' })
    await menu.trigger('keydown', { key: 'Escape' })
    expect(wrapper.get('#indicator-help-psychology').classes()).not.toContain('open')
    expect(wrapper.find('[role="menu"]').exists()).toBe(true)
    expect(wrapper.emitted('toggle')).toBeUndefined()
  })

  it('? 클릭은 설명만 열고 닫으며 지표를 토글하지 않고 다른 설명을 열면 앞의 것은 닫힌다', async () => {
    const wrapper = await opened()

    await wrapper.get('[data-item="rsi"] .help-mark').trigger('click')
    expect(wrapper.get('#indicator-help-rsi').classes()).toContain('open')
    await wrapper.get('[data-item="obv"] .help-mark').trigger('click')
    expect(wrapper.get('#indicator-help-rsi').classes()).not.toContain('open')
    expect(wrapper.get('#indicator-help-obv').classes()).toContain('open')
    await wrapper.get('[data-item="obv"] .help-mark').trigger('click')
    expect(wrapper.get('#indicator-help-obv').classes()).not.toContain('open')
    expect(wrapper.emitted('toggle')).toBeUndefined()
  })

  it('마우스를 올리고 150ms 뒤에 열리며 치우면 닫히고 비활성 VWAP의 설명도 열린다', async () => {
    vi.useFakeTimers()
    const wrapper = await opened({ interval: 'DAY' })
    const mark = wrapper.get('[data-item="vwap"] .help-mark')

    await mark.trigger('mouseenter')
    await vi.advanceTimersByTimeAsync(100)
    expect(wrapper.get('#indicator-help-vwap').classes()).not.toContain('open')
    await vi.advanceTimersByTimeAsync(60)
    expect(wrapper.get('#indicator-help-vwap').classes()).toContain('open')

    await mark.trigger('mouseleave')
    await vi.advanceTimersByTimeAsync(200)
    expect(wrapper.get('#indicator-help-vwap').classes()).not.toContain('open')
  })

  it('터치로 연 설명은 설명 안을 누르면 유지되고 메뉴 안의 설명 바깥을 누르면 메뉴는 둔 채 닫힌다', async () => {
    const wrapper = await opened()
    const mark = wrapper.get('[data-item="dmi"] .help-mark')
    await mark.trigger('pointerdown')
    await mark.trigger('click')
    expect(wrapper.get('#indicator-help-dmi').classes()).toContain('open')

    await wrapper.get('#indicator-help-dmi').trigger('pointerdown')
    await wrapper.get('#indicator-help-dmi').trigger('click')
    expect(wrapper.get('#indicator-help-dmi').classes()).toContain('open')

    await wrapper.get('#indicator-group-PANEL').trigger('pointerdown')
    expect(wrapper.get('#indicator-help-dmi').classes()).not.toContain('open')
    expect(wrapper.find('[role="menu"]').exists()).toBe(true)
    expect(wrapper.emitted('toggle')).toBeUndefined()

    await mark.trigger('pointerdown')
    await mark.trigger('click')
    await wrapper.get('[data-item="cci"]').trigger('pointerdown')
    expect(wrapper.get('#indicator-help-dmi').classes()).not.toContain('open')
  })

  it('메뉴를 닫으면 열린 설명도 닫힌다', async () => {
    const wrapper = await opened()
    await wrapper.get('[data-item="cci"] .help-mark').trigger('click')

    await wrapper.get('button[aria-haspopup="true"]').trigger('click')
    await wrapper.get('button[aria-haspopup="true"]').trigger('click')

    expect(wrapper.get('#indicator-help-cci').classes()).not.toContain('open')
  })
})
