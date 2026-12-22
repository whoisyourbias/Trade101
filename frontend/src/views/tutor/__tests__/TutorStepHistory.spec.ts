import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { CheckpointResult, TutorialStep } from '@/types/tutor'
import TutorStepHistory from '../TutorStepHistory.vue'

const step = (id: string, instruction: string) => ({ id, type: 'INFO', instruction }) as TutorialStep
const steps = [step('s1', '첫 안내'), step('s2', '지금 할 일'), step('s3', '현재가가 10,200원으로 바뀌었어요')]
const stocks = [{ symbol: 'AAA', name: '가상전자', prices: [10000] }]

describe('단계 진행 목록', () => {
  it('지난 단계와 현재 위치는 보여 주고 아직 오지 않은 단계는 개수만 보인다', () => {
    const view = mount(TutorStepHistory, { props: { steps, stepIndex: 1, records: {}, stocks } })
    expect(view.text()).toContain('첫 안내')
    // 지금 단계의 안내문은 화면 위에 크게 나오므로 되풀이하지 않는다.
    expect(view.get('.current').text()).toBe('2. 지금 단계')
    expect(view.text()).not.toContain('지금 할 일')
    expect(view.get('[data-test="upcoming"]').text()).toBe('남은 단계 1개')
    expect(view.text()).not.toContain('10,200원')
  })

  it('마지막 단계에서는 남은 단계 줄이 없다', () => {
    const view = mount(TutorStepHistory, { props: { steps, stepIndex: 2, records: {}, stocks } })
    expect(view.find('[data-test="upcoming"]').exists()).toBe(false)
  })

  it('끝난 주문과 적용된 모범 행동을 종목명으로 보여 준다', () => {
    const order = { id: 'a', type: 'ACTION', instruction: '매수하세요.' } as TutorialStep
    const applied = { stepId: 'a', action: 'BUY' as const, symbol: 'AAA', orderType: 'MARKET' as const, quantity: 4, limitPrice: null }
    const result = { stepId: 'a', attempt: 2, result: 'EXHAUSTED', feedback: '해설', canRetry: false, appliedSolution: applied } as CheckpointResult
    const records = { a: [{ action: { stepId: 'a', action: 'BUY' as const, symbol: 'AAA', orderType: 'MARKET' as const, quantity: 1 }, result }] }
    const view = mount(TutorStepHistory, { props: { steps: [order, step('s2', '다음')], stepIndex: 1, records, stocks } })
    expect(view.get('[data-test="history-a"]').text()).toContain('가상전자 매수 시장가 1주')
    expect(view.text()).toContain('적용된 모범 행동: 가상전자 매수 시장가 4주')
    expect(view.text()).not.toContain('AAA')
  })
})
