import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { ActionType } from '@/types/tutor'
import TutorOrderForm from '../TutorOrderForm.vue'

const stocks = [{ symbol: 'AAA', name: '가상전자', prices: [10000] }]

function mountForm(allowedActions: ActionType[] = ['BUY', 'SELL', 'HOLD']) {
  return mount(TutorOrderForm, { props: { stepId: 'a', allowedActions, stocks, tick: 0 } })
}

describe('튜터 주문창', () => {
  it('실제 주문 화면처럼 방향을 고른 뒤 지정가를 기본으로 수량과 가격을 받는다', async () => {
    const view = mountForm()
    expect(view.find('form').exists()).toBe(false)
    await view.get('[data-action="BUY"]').trigger('click')
    expect(view.get('h3').text()).toBe('매수 주문')
    expect(view.findAll('[data-order-type]').map((button) => button.text())).toEqual(['지정가', '시장가'])
    expect(view.get('[data-order-type="LIMIT"]').attributes('aria-pressed')).toBe('true')
    expect(view.findAll('label').map((label) => label.text())).toEqual(['수량 (주)', '가격 (원)'])
  })

  it('확인 화면에서 최종 제출해야 주문을 보내고, 뒤에는 입력한 값이 남는다', async () => {
    const view = mountForm()
    await view.get('[data-action="BUY"]').trigger('click')
    await view.get('[data-test="quantity"]').setValue('5')
    await view.get('[data-test="limit-price"]').setValue('9500')
    await view.get('form').trigger('submit')
    expect(view.emitted('submit')).toBeUndefined()
    expect(view.get('[data-test="confirmation"]').text()).toContain('9,500원')

    await view.get('[data-test="submit-order"]').trigger('click')
    expect(view.emitted('submit')).toEqual([[{ stepId: 'a', action: 'BUY', symbol: 'AAA', orderType: 'LIMIT', quantity: 5, limitPrice: 9500 }]])
    expect((view.get('[data-test="limit-price"]').element as HTMLInputElement).value).toBe('9500')
  })

  it('수정을 누르면 보내지 않고 입력 화면으로 돌아간다', async () => {
    const view = mountForm()
    await view.get('[data-action="SELL"]').trigger('click')
    await view.get('[data-order-type="MARKET"]').trigger('click')
    await view.get('[data-test="quantity"]').setValue('5')
    await view.get('form').trigger('submit')
    await view.get('[data-test="edit-order"]').trigger('click')
    expect(view.find('form').exists()).toBe(true)
    expect(view.emitted('submit')).toBeUndefined()
  })

  it.each(['', '0', '1.5', '-3', '다섯'])('수량이 %j이면 확인으로 넘어가지 않고 이유를 알린다', async (quantity) => {
    const view = mountForm()
    await view.get('[data-action="BUY"]').trigger('click')
    await view.get('[data-order-type="MARKET"]').trigger('click')
    await view.get('[data-test="quantity"]').setValue(quantity)
    await view.get('form').trigger('submit')
    expect(view.get('[role="alert"]').text()).toContain('정수를 입력해 주세요')
    expect(view.find('[data-test="confirmation"]').exists()).toBe(false)
  })

  it('관망은 바로 제출하고, 허용되지 않은 단계에는 버튼이 없다', async () => {
    const view = mountForm()
    await view.get('[data-action="HOLD"]').trigger('click')
    expect(view.emitted('submit')).toEqual([[{ stepId: 'a', action: 'HOLD' }]])
    expect(mountForm(['BUY']).find('[data-action="HOLD"]').exists()).toBe(false)
  })

  it('다음 단계로 넘어가면 입력을 비운다', async () => {
    const view = mountForm()
    await view.get('[data-action="BUY"]').trigger('click')
    await view.get('[data-test="quantity"]').setValue('5')
    await view.setProps({ stepId: 'b' })
    expect(view.find('form').exists()).toBe(false)
    await view.get('[data-action="BUY"]').trigger('click')
    expect((view.get('[data-test="quantity"]').element as HTMLInputElement).value).toBe('')
  })
})
