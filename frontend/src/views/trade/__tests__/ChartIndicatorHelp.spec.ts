import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ChartIndicatorHelp from '../ChartIndicatorHelp.vue'
import { indicatorGuideFooter, indicatorGuides } from '@/utils/indicatorGuides'

function help(open = false) {
  return mount(ChartIndicatorHelp, {
    props: { id: 'indicator-help-obv', kind: 'OBV', open, 'onUpdate:open': () => undefined },
  })
}

afterEach(() => {
  vi.useRealTimers()
})

describe('지표 설명 말풍선', () => {
  it('닫혀 있어도 낭독용 설명을 tooltip으로 두고 요약·읽는 법·주의·공통 문구를 담는다', () => {
    const wrapper = help()
    const tooltip = wrapper.get('#indicator-help-obv')

    expect(tooltip.attributes('role')).toBe('tooltip')
    expect(tooltip.classes()).not.toContain('open')
    expect(wrapper.get('.help-mark').attributes('aria-hidden')).toBe('true')
    for (const text of [indicatorGuides.OBV.summary, indicatorGuides.OBV.howToRead, indicatorGuides.OBV.caution, indicatorGuideFooter]) {
      expect(tooltip.text()).toContain(text)
    }
  })

  it('마우스를 올리면 150ms 뒤에 열기를, 벗어나면 닫기를 알린다', async () => {
    vi.useFakeTimers()
    const wrapper = help()
    const mark = wrapper.get('.help-mark')

    await mark.trigger('mouseenter')
    await vi.advanceTimersByTimeAsync(149)
    expect(wrapper.emitted('update:open')).toBeUndefined()
    await vi.advanceTimersByTimeAsync(1)
    expect(wrapper.emitted('update:open')).toEqual([[true]])

    await wrapper.setProps({ open: true })
    await mark.trigger('mouseleave')
    await vi.advanceTimersByTimeAsync(200)
    expect(wrapper.emitted('update:open')).toEqual([[true], [false]])
  })

  it('잠깐 스치고 벗어나면 열지 않는다', async () => {
    vi.useFakeTimers()
    const wrapper = help()

    await wrapper.get('.help-mark').trigger('mouseenter')
    await vi.advanceTimersByTimeAsync(80)
    await wrapper.get('.help-mark').trigger('mouseleave')
    await vi.advanceTimersByTimeAsync(300)

    expect(wrapper.emitted('update:open')?.some(([value]) => value === true)).not.toBe(true)
  })

  it('클릭은 열림을 뒤집고 부모로 전파되지 않는다', async () => {
    const parentClick = vi.fn<() => void>()
    const wrapper = mount({
      components: { ChartIndicatorHelp },
      template: '<div @click="parentClick"><ChartIndicatorHelp id="h" kind="CCI" :open="true" /></div>',
      setup: () => ({ parentClick }),
    })
    const child = wrapper.getComponent(ChartIndicatorHelp)

    await wrapper.get('.help-mark').trigger('click')

    expect(child.emitted('update:open')).toEqual([[false]])
    expect(parentClick).not.toHaveBeenCalled()
  })
})
