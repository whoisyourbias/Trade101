import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import TutorPrompt from '../TutorPrompt.vue'

describe('튜터 지문 표시', () => {
  it('소수점과 공백을 보존하고 요청 뒤의 설명은 강조하지 않는다', () => {
    const text = '[가상 예시] 비용은 0.2%입니다.  해당 비용을 짚으세요. (매도 시점)'
    const view = mount(TutorPrompt, { props: { text } })
    expect(view.element.textContent).toBe(text)
    expect(view.findAll('.prompt > *')).toHaveLength(3)
    expect(view.get('strong').text()).toBe('해당 비용을 짚으세요.')
  })

  it('질문과 입력 지시만 있으면 빈 설명 없이 두 문장을 차례로 강조한다', () => {
    const text = '두 종목을 합친 총평가손익은 얼마인가요? 손실이면 음수로, 원 단위로 입력해 보세요.'
    const view = mount(TutorPrompt, { props: { text } })
    expect(view.element.textContent).toBe(text)
    expect(view.findAll('strong')).toHaveLength(2)
    expect(view.find('.prompt > span').exists()).toBe(false)
  })

  it('안내 전용 단계에서는 요청처럼 끝나는 문장도 강조하지 않는다', () => {
    const text = '현재가가 9,000원으로 바뀌었어요. 잔고를 확인해 보세요.'
    const view = mount(TutorPrompt, { props: { text, info: true } })
    expect(view.element.textContent).toBe(text)
    expect(view.find('strong').exists()).toBe(false)
  })

  it('질문 경계를 알 수 없으면 지문 전체를 한 번 보여 준다', () => {
    const text = '주문이 체결됐습니다. 잔고 확인'
    const view = mount(TutorPrompt, { props: { text } })
    expect(view.element.textContent).toBe(text)
    expect(view.get('strong').text()).toBe(text)
  })
})
