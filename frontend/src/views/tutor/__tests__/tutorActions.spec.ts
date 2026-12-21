import { describe, expect, it } from 'vitest'
import type { Answer, StepResult, TutorAction, TutorialStep } from '@/types/tutor'
import {
  applyCheckpointResult, checkpointActions, isLastPractice, isStepFinished, portfolioRequestActions, portfolioStepId,
} from '../tutorActions'

const answers: Record<'SELECT' | 'CHOICE' | 'NUMBER', { right: Answer; wrong: Answer; wrongAgain: Answer }> = {
  SELECT: {
    right: { type: 'SELECT', targetId: 'sell-price' },
    wrong: { type: 'SELECT', targetId: 'buy-price' },
    wrongAgain: { type: 'SELECT', targetId: 'quantity' },
  },
  CHOICE: {
    right: { type: 'CHOICE', choiceId: 'prior-bid' },
    wrong: { type: 'CHOICE', choiceId: 'wrong-bid' },
    wrongAgain: { type: 'CHOICE', choiceId: 'late-bid' },
  },
  NUMBER: {
    right: { type: 'NUMBER', value: 0, unit: '주' },
    wrong: { type: 'NUMBER', value: 1, unit: '주' },
    wrongAgain: { type: 'NUMBER', value: 2, unit: '주' },
  },
}

/** 판정 결과를 차례로 반영하고 매 요청의 actions를 남긴다. */
function play(attempts: { action: TutorAction; result: StepResult }[]) {
  let valid: TutorAction[] = []
  const requests: TutorAction[][] = []
  for (const { action, result } of attempts) {
    requests.push(checkpointActions(valid, action))
    valid = applyCheckpointResult(valid, action, result)
  }
  return { valid, requests }
}

const step = (id: string, type: TutorialStep['type']): TutorialStep => ({ id, type, tick: 0, concept: 'c', instruction: '' })

describe('답변 3방식 × 3경로의 실습 기록', () => {
  describe.each(Object.entries(answers))('%s', (_, { right, wrong, wrongAgain }) => {
    const at = (answer: Answer): TutorAction => ({ stepId: 's1', answer })

    it('첫 정답은 한 건을 남긴다', () => {
      const { valid, requests } = play([{ action: at(right), result: 'CORRECT' }])
      expect(requests).toEqual([[at(right)]])
      expect(valid).toEqual([at(right)])
    })

    it('재시도 정답은 첫 오답과 정답을 모두 남긴다', () => {
      const { valid, requests } = play([
        { action: at(wrong), result: 'INCORRECT' },
        { action: at(right), result: 'CORRECT' },
      ])
      expect(requests).toEqual([[at(wrong)], [at(wrong), at(right)]])
      expect(valid).toEqual([at(wrong), at(right)])
    })

    it('소진은 두 오답을 모두 남긴다', () => {
      const { valid, requests } = play([
        { action: at(wrong), result: 'INCORRECT' },
        { action: at(wrongAgain), result: 'EXHAUSTED' },
      ])
      expect(requests[1]).toEqual([at(wrong), at(wrongAgain)])
      expect(valid).toEqual([at(wrong), at(wrongAgain)])
    })
  })
})

describe('거절과 진입 잔고', () => {
  it('거절된 주문은 다음 기록에서 뺀다', () => {
    const tooMany: TutorAction = { stepId: 'a', action: 'SELL', symbol: 'AAA', orderType: 'MARKET', quantity: 5 }
    const fixed: TutorAction = { stepId: 'a', action: 'SELL', symbol: 'AAA', orderType: 'MARKET', quantity: 4 }
    const { valid, requests } = play([
      { action: tooMany, result: 'REJECTED' },
      { action: fixed, result: 'CORRECT' },
    ])
    expect(requests).toEqual([[tooMany], [fixed]])
    expect(valid).toEqual([fixed])
  })

  it('진입 잔고 요청은 앞선 실습 기록을 복사해 보낸다', () => {
    const valid: TutorAction[] = [{ stepId: 'a', action: 'HOLD' }]
    const request = portfolioRequestActions(valid)
    expect(request).toEqual(valid)
    expect(request).not.toBe(valid)
  })
})

describe('공유 명세 예시', () => {
  it('2-5는 다섯 번의 시도를 같은 순서로 보낸다', () => {
    const s1: TutorAction = { stepId: 's1', answer: { type: 'SELECT', targetId: 'sell-price' } }
    const s2wrong: TutorAction = { stepId: 's2', answer: { type: 'CHOICE', choiceId: 'wrong-bid' } }
    const s2: TutorAction = { stepId: 's2', answer: { type: 'CHOICE', choiceId: 'prior-bid' } }
    const s3wrong: TutorAction = { stepId: 's3', answer: { type: 'NUMBER', value: 1, unit: '주' } }
    const s3again: TutorAction = { stepId: 's3', answer: { type: 'NUMBER', value: 2, unit: '주' } }
    const { valid } = play([
      { action: s1, result: 'CORRECT' },
      { action: s2wrong, result: 'INCORRECT' },
      { action: s2, result: 'CORRECT' },
      { action: s3wrong, result: 'INCORRECT' },
      { action: s3again, result: 'EXHAUSTED' },
    ])
    expect(valid).toEqual([s1, s2wrong, s2, s3wrong, s3again])
  })

  it('3-1은 주문과 답변을 같은 배열에서 순서대로 보낸다', () => {
    const steps: TutorAction[] = [
      { stepId: 'a', action: 'BUY', symbol: 'AAA', orderType: 'LIMIT', quantity: 4, limitPrice: 9500 },
      { stepId: 'b', answer: { type: 'CHOICE', choiceId: 'cash-reserved' } },
      { stepId: 'c', action: 'BUY', symbol: 'AAA', orderType: 'MARKET', quantity: 6 },
      { stepId: 'd', answer: { type: 'CHOICE', choiceId: 'released-in-example' } },
    ]
    const { valid, requests } = play(steps.map((action) => ({ action, result: 'CORRECT' as const })))
    expect(valid).toEqual(steps)
    expect(requests[3]).toEqual(steps)
  })
})

describe('단계 위치', () => {
  const steps = [step('i1', 'INFO'), step('a', 'ACTION'), step('i2', 'INFO'), step('b', 'ANSWER'), step('i3', 'INFO')]

  it('정답과 소진만 단계를 마친다', () => {
    expect(['CORRECT', 'EXHAUSTED', 'INCORRECT', 'REJECTED'].map((result) => isStepFinished(result as StepResult)))
      .toEqual([true, true, false, false])
  })

  it('남은 실습이 없으면 마지막 실습이다', () => {
    expect(isLastPractice(steps, 1)).toBe(false)
    expect(isLastPractice(steps, 3)).toBe(true)
  })

  it('안내 단계의 잔고는 다음 실습 기준으로 조회한다', () => {
    expect(portfolioStepId(steps, 0)).toBe('a')
    expect(portfolioStepId(steps, 3)).toBe('b')
    expect(portfolioStepId(steps, 4)).toBeNull()
  })
})
