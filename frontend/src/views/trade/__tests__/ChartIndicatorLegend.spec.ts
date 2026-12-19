import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ChartIndicatorLegend from '../ChartIndicatorLegend.vue'

describe('보조지표 범례', () => {
  it('이름이 숫자로 끝나도 값과 붙지 않게 한 칸 띄운다', () => {
    const wrapper = mount(ChartIndicatorLegend, {
      props: {
        entries: [{ group: '일목(9,26,52)', color: '#000', items: [{ name: '선행1', value: '217,475' }, { name: '선행2', value: null }] }],
        inProgress: false,
      },
    })

    expect(wrapper.text()).toContain('선행1 217,475')
    expect(wrapper.text()).toContain('선행2 계산 구간 부족')
  })
})
