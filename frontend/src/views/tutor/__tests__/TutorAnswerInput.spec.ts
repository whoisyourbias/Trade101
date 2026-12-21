import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import TutorAnswerInput from '../TutorAnswerInput.vue'

describe('답변 입력', () => {
  it('보기 선택형은 고른 보기를 제출한다', async () => {
    const view = mount(TutorAnswerInput, {
      props: { stepId: 's2', spec: { type: 'CHOICE', choices: [{ id: 'prior-bid', text: '먼저 접수된 매수 호가' }, { id: 'wrong-bid', text: '나중 호가' }] } },
    })
    expect(view.get('[data-test="submit-answer"]').attributes('disabled')).toBeDefined()
    await view.get('[data-choice="prior-bid"]').setValue(true)
    await view.get('form').trigger('submit')
    expect(view.emitted('submit')).toEqual([[{ type: 'CHOICE', choiceId: 'prior-bid' }]])
  })

  it('숫자 입력형은 문항의 단위와 함께 제출하고 값이 없으면 제출할 수 없다', async () => {
    const view = mount(TutorAnswerInput, { props: { stepId: 's3', spec: { type: 'NUMBER', unit: '주' } } })
    expect(view.get('[data-test="unit"]').text()).toBe('주')
    await view.get('form').trigger('submit')
    expect(view.emitted('submit')).toBeUndefined()
    await view.get('[data-test="number-input"]').setValue('0')
    await view.get('form').trigger('submit')
    expect(view.emitted('submit')).toEqual([[{ type: 'NUMBER', value: 0, unit: '주' }]])
  })

  it('화면 항목 선택형은 자료에서 고른 대상을 제출한다', async () => {
    const spec = { type: 'SELECT' as const, targets: [{ id: 'sell-price', rowId: 'r1', field: 'limitPrice', label: '매도 지정가' }] }
    const view = mount(TutorAnswerInput, { props: { stepId: 's1', spec, selectedTargetId: null } })
    expect(view.get('[data-test="select-state"]').text()).toContain('칸을 눌러')
    await view.setProps({ selectedTargetId: 'sell-price' })
    expect(view.get('[data-test="select-state"]').text()).toBe('고른 항목: 매도 지정가')
    await view.get('form').trigger('submit')
    expect(view.emitted('submit')).toEqual([[{ type: 'SELECT', targetId: 'sell-price' }]])
  })

  it('단계가 바뀌면 입력을 비운다', async () => {
    const view = mount(TutorAnswerInput, { props: { stepId: 'a', spec: { type: 'NUMBER', unit: '원' } } })
    await view.get('[data-test="number-input"]').setValue('100')
    await view.setProps({ stepId: 'b' })
    expect((view.get('[data-test="number-input"]').element as HTMLInputElement).value).toBe('')
  })
})
