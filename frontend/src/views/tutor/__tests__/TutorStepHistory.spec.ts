import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { TutorialStep } from '@/types/tutor'
import TutorStepHistory from '../TutorStepHistory.vue'

const step = (id: string, instruction: string) => ({ id, type: 'INFO', instruction }) as TutorialStep
const steps = [step('s1', '첫 안내'), step('s2', '지금 할 일'), step('s3', '현재가가 10,200원으로 바뀌었어요')]

describe('단계 진행 목록', () => {
  it('지난 단계와 현재 위치는 보여 주고 아직 오지 않은 단계는 개수만 보인다', () => {
    const view = mount(TutorStepHistory, { props: { steps, stepIndex: 1, records: {} } })
    expect(view.text()).toContain('첫 안내')
    // 지금 단계의 안내문은 화면 위에 크게 나오므로 되풀이하지 않는다.
    expect(view.get('.current').text()).toBe('2. 지금 단계')
    expect(view.text()).not.toContain('지금 할 일')
    expect(view.get('[data-test="upcoming"]').text()).toBe('남은 단계 1개')
    expect(view.text()).not.toContain('10,200원')
  })

  it('마지막 단계에서는 남은 단계 줄이 없다', () => {
    const view = mount(TutorStepHistory, { props: { steps, stepIndex: 2, records: {} } })
    expect(view.find('[data-test="upcoming"]').exists()).toBe(false)
  })
})
