import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { TutorialStep } from '@/types/tutor'
import TutorStepHistory from '../TutorStepHistory.vue'

const step = (id: string, instruction: string) => ({ id, type: 'INFO', instruction }) as TutorialStep
const steps = [step('s1', '첫 안내'), step('s2', '지금 할 일'), step('s3', '현재가가 10,200원으로 바뀌었어요')]

describe('단계 진행 목록', () => {
  it('현재 위치와 지난 단계는 보여 주고 아직 오지 않은 단계는 번호만 보인다', () => {
    const view = mount(TutorStepHistory, { props: { steps, stepIndex: 1, records: {} } })
    expect(view.get('[data-test="progress"]').text()).toBe('2 / 3 단계')
    expect(view.text()).toContain('첫 안내')
    expect(view.text()).toContain('지금 할 일')
    expect(view.get('[data-test="upcoming"]').text()).toBe('남은 단계 1개')
    expect(view.text()).not.toContain('10,200원')
  })

  it('마지막 단계에서는 남은 단계 줄이 없다', () => {
    const view = mount(TutorStepHistory, { props: { steps, stepIndex: 2, records: {} } })
    expect(view.find('[data-test="upcoming"]').exists()).toBe(false)
  })
})
