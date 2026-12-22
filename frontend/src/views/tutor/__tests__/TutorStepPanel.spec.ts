import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { CheckpointResult, Portfolio, StepResult, TutorialStep } from '@/types/tutor'
import TutorStepPanel from '../TutorStepPanel.vue'

const portfolio: Portfolio = {
  tick: 0, cash: 100000, reservedCash: 0, holdings: [], pendingOrders: [], totalPurchaseAmount: 0,
  totalMarketValue: 0, totalUnrealizedPnl: 0, totalReturnRate: 0, realizedPnl: 0, totalAssets: 100000,
}
const stocks = [{ symbol: 'AAA', name: '가상전자', prices: [10000, 10500] }]
const answerStep: TutorialStep = {
  id: 's3', type: 'ANSWER', tick: 1, concept: 'order-amend-cancel', instruction: '취소할 수 있는 수량을 입력하세요.', guided: false,
  material: { kind: 'ORDER_HISTORY', source: 'EXAMPLE', data: { rows: [{ id: 'trade', time: '10:01', ordered: 10, filled: 10, remaining: 0 }] } },
  answerSpec: { type: 'NUMBER', unit: '주' },
}
const orderStep: TutorialStep = { id: 'a', type: 'ACTION', tick: 0, concept: 'c', instruction: '매수하세요.', allowedActions: ['HOLD', 'BUY'], guided: true }

function checkpoint(result: StepResult, extra: Partial<CheckpointResult> = {}): CheckpointResult {
  return { stepId: 's3', attempt: 1, result, feedback: `${result} 문구`, canRetry: result === 'INCORRECT', portfolio, ...extra }
}

function mountPanel(step: TutorialStep, lastResult: CheckpointResult | null, canAdvance = false) {
  return mount(TutorStepPanel, {
    props: { step, stepIndex: 1, stepCount: 4, stocks, entryPortfolio: portfolio, lastResult, inputError: '', retryError: '', pending: false, canAdvance, isLastStep: false },
  })
}

describe('단계 패널', () => {
  it('단계 시점의 현재 가격과 자료를 보여 준다', () => {
    const view = mountPanel(answerStep, null)
    expect(view.text()).toContain('10,500원')
    expect(view.text()).toContain('주문 내역')
  })

  it('진행 정도를 막대와 단계 수로 보여 준다', () => {
    const view = mountPanel(answerStep, null)
    expect(view.get('[data-test="progress"]').text()).toBe('2 / 4 단계, 자료 읽기')
    const bar = view.get('[role="progressbar"]')
    expect(bar.attributes('aria-valuenow')).toBe('2')
    expect(bar.get('span').attributes('style')).toContain('width: 50%')
  })

  it('첫 오답에는 단서만 보이고 정답은 보이지 않는다', () => {
    const view = mountPanel(answerStep, checkpoint('INCORRECT'))
    expect(view.get('[data-test="feedback"]').text()).toContain('INCORRECT 문구')
    expect(view.find('[data-test="revealed"]').exists()).toBe(false)
    expect(view.find('[data-test="submit-answer"]').exists()).toBe(true)
  })

  it('소진되면 공개된 정답을 보여 주고 입력을 닫는다', () => {
    const view = mountPanel(answerStep, checkpoint('EXHAUSTED', { revealedAnswer: { type: 'NUMBER', value: 0, unit: '주' } }), true)
    expect(view.get('[data-test="revealed"]').text()).toBe('정답: 0주')
    expect(view.find('[data-test="submit-answer"]').exists()).toBe(false)
    expect(view.get('[data-test="advance"]').text()).toBe('다음 단계')
  })

  it('주문 소진에는 적용된 모범 행동을 보여 준다', () => {
    const applied = { stepId: 'a', action: 'BUY' as const, symbol: 'AAA', orderType: 'MARKET' as const, quantity: 4, limitPrice: null }
    const view = mountPanel(orderStep, checkpoint('EXHAUSTED', { appliedSolution: applied }), true)
    expect(view.get('[data-test="applied"]').text()).toBe('적용된 모범 행동: 가상전자 매수 시장가 4주')
  })

  it('거절되면 같은 단계에서 고쳐 제출할 수 있다고 안내한다', () => {
    const view = mountPanel(orderStep, checkpoint('REJECTED'))
    expect(view.text()).toContain('시도 횟수는 줄지 않았어요')
    expect(view.find('[data-action="BUY"]').exists()).toBe(true)
  })

  it('허용된 행동을 매수·매도·관망 순서로 보여 주고 주문을 제출한다', async () => {
    const view = mountPanel(orderStep, null)
    expect(view.findAll('[data-action]').map((input) => input.attributes('data-action'))).toEqual(['BUY', 'HOLD'])
    await view.get('[data-action="BUY"]').trigger('click')
    await view.get('[data-order-type="MARKET"]').trigger('click')
    await view.get('[data-test="quantity"]').setValue('4')
    await view.get('form').trigger('submit')
    await view.get('[data-test="submit-order"]').trigger('click')
    expect(view.emitted('submit')).toEqual([[{ stepId: 'a', action: 'BUY', symbol: 'AAA', orderType: 'MARKET', quantity: 4 }]])
  })

  it('입력 오류는 서버 문구를 그대로 보여 준다', () => {
    const view = mount(TutorStepPanel, {
      props: { step: answerStep, stepIndex: 1, stepCount: 4, stocks, entryPortfolio: portfolio, lastResult: null, inputError: '문항에 표시된 단위로 입력해 주세요.', retryError: '', pending: false, canAdvance: false, isLastStep: false },
    })
    expect(view.get('[data-test="input-error"]').text()).toBe('문항에 표시된 단위로 입력해 주세요.')
  })

  it('일시 오류에는 진행이 남아 있다고 알리고 다시 시도를 보낸다', async () => {
    const view = mountPanel(answerStep, checkpoint('CORRECT'), true)
    await view.setProps({ retryError: '연결할 수 없습니다.' })
    expect(view.get('[data-test="retry-error"]').text()).toContain('연결할 수 없습니다.')
    expect(view.find('[data-test="advance"]').exists()).toBe(false)
    await view.get('[data-test="retry"]').trigger('click')
    expect(view.emitted('retry')).toHaveLength(1)
  })
})
