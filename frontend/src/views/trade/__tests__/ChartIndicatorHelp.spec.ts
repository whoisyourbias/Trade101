import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ChartIndicatorHelp from '../ChartIndicatorHelp.vue'
import { indicatorGuideFooter, indicatorGuides } from '@/utils/indicatorGuides'

function help(open = false) {
  return mount(ChartIndicatorHelp, {
    props: { id: 'indicator-help-obv', kind: 'OBV', open, 'onUpdate:open': () => undefined },
  })
}

type Page = { width: number; height: number; scrollHeight: number }
type Box = { top: number; bottom: number; right: number }

// jsdom은 배치를 계산하지 않으므로 화면 크기와 위로 맞추기 전 말풍선 위치를 직접 정한다.
function layout(page: Page, bubble: Box) {
  const root = document.documentElement
  // window.innerWidth는 세로 스크롤바 폭(19px)을 포함한다.
  vi.spyOn(window, 'innerWidth', 'get').mockReturnValue(page.width + 19)
  vi.spyOn(root, 'clientWidth', 'get').mockReturnValue(page.width)
  vi.spyOn(root, 'clientHeight', 'get').mockReturnValue(page.height)
  vi.spyOn(root, 'scrollHeight', 'get').mockReturnValue(page.scrollHeight)
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function (this: HTMLElement) {
    return DOMRect.fromRect(this.classList.contains('help-bubble')
      ? { x: bubble.right - 280, y: bubble.top, width: 280, height: bubble.bottom - bubble.top }
      : { x: 0, y: 0, width: 0, height: 0 })
  })
}

async function opened(page: Page, bubble: Box) {
  layout(page, bubble)
  const wrapper = help()
  await wrapper.setProps({ open: true })
  await flushPromises()
  return wrapper.get('.help-bubble').classes()
}

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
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

  it('페이지 바닥을 넘으면 위로 펼쳐 페이지를 늘리지 않는다', async () => {
    // 늘어난 페이지에 스크롤바가 생기면 '?'가 커서 밖으로 밀려 열림·닫힘이 반복된다.
    const classes = await opened({ width: 1200, height: 1091, scrollHeight: 1091 }, { top: 1000, bottom: 1115, right: 900 })

    expect(classes).toContain('raised')
  })

  it('화면 아래로 잘리면 위로 펼친다', async () => {
    const classes = await opened({ width: 1200, height: 800, scrollHeight: 1500 }, { top: 700, bottom: 830, right: 900 })

    expect(classes).toContain('raised')
  })

  it('아래에 공간이 있으면 항목 위쪽에 맞춰 펼친다', async () => {
    const classes = await opened({ width: 1200, height: 800, scrollHeight: 1500 }, { top: 300, bottom: 430, right: 900 })

    expect(classes).not.toContain('raised')
    expect(classes).not.toContain('flipped')
  })

  it('스크롤바를 뺀 화면 폭을 넘으면 왼쪽으로 펼친다', async () => {
    const classes = await opened({ width: 1181, height: 800, scrollHeight: 1500 }, { top: 300, bottom: 430, right: 1190 })

    expect(classes).toContain('flipped')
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
