import { mount, RouterLinkStub } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import type { Quiz, QuizAttemptResult } from '@/types/tutor'
import TutorQuiz from '../TutorQuiz.vue'
import TutorQuizResult from '../TutorQuizResult.vue'

const quiz: Quiz = {
  passScore: 2,
  questions: [
    { id: 'q1', concept: 'order-type', question: '지정가 주문은?', choices: [{ id: 'a', text: '가격을 정한다' }, { id: 'b', text: '바로 산다' }] },
    { id: 'q2', concept: 'order-execution', question: '체결 순서는?', choices: [{ id: 'c', text: '가격·시간 우선' }, { id: 'd', text: '무작위' }] },
  ],
}
const global = { stubs: { RouterLink: RouterLinkStub } }

describe('완료 퀴즈', () => {
  it('모든 문항에 답해야 제출할 수 있고 문항 순서대로 답을 보낸다', async () => {
    const view = mount(TutorQuiz, { props: { quiz, pending: false, error: null }, global })
    await view.get('[data-choice="q1:a"]').setValue(true)
    expect(view.get('[data-test="submit-quiz"]').attributes('disabled')).toBeDefined()
    await view.get('form').trigger('submit')
    expect(view.emitted('submit')).toBeUndefined()

    await view.get('[data-choice="q2:d"]').setValue(true)
    await view.get('form').trigger('submit')
    expect(view.emitted('submit')).toEqual([[[{ questionId: 'q1', choiceId: 'a' }, { questionId: 'q2', choiceId: 'd' }]]])
  })

  it('이미 제출한 퀴즈 안내와 홈 이동을 보여 준다', () => {
    const view = mount(TutorQuiz, { props: { quiz, pending: false, error: { action: 'home', message: '이미 제출한 퀴즈입니다.' } }, global })
    expect(view.get('[data-test="quiz-error"]').text()).toBe('이미 제출한 퀴즈입니다.')
    expect(view.findComponent(RouterLinkStub).props('to')).toEqual({ name: 'tutor-home' })
  })
})

describe('퀴즈 결과', () => {
  const result: QuizAttemptResult = {
    attemptId: 3, score: 1, questionCount: 2, passed: false,
    results: [
      { questionId: 'q1', choiceId: 'a', correct: true, answerId: 'a', explanation: '지정가는 가격을 정해요.' },
      { questionId: 'q2', choiceId: 'd', correct: false, answerId: 'c', explanation: '가격이 같으면 먼저 낸 주문이 먼저예요.' },
    ],
    finalFeedback: { message: '조금만 더 확인해 봐요.', reviewConcepts: [{ id: 'order-execution', name: '체결 원리' }], source: 'TEMPLATE' },
  }

  it('점수, 문항별 내 답·정답·해설, 최종 피드백과 틀린 개념을 보여 준다', () => {
    const view = mount(TutorQuizResult, { props: { quiz, result }, global })
    expect(view.get('[data-test="score"]').text()).toContain('2문항 중 1문항 정답')
    expect(view.get('[data-test="score"]').text()).toContain('미통과')
    expect(view.get('[data-result="q2"]').text()).toContain('내 답: 무작위 · 오답')
    expect(view.get('[data-result="q2"]').text()).toContain('정답: 가격·시간 우선')
    expect(view.get('[data-result="q2"]').text()).toContain('먼저 낸 주문')
    expect(view.get('[data-result="q1"]').text()).not.toContain('정답: ')
    expect(view.get('[data-test="final-feedback"]').text()).toContain('조금만 더 확인해 봐요.')
    expect(view.get('[data-test="review-concepts"]').text()).toContain('체결 원리')
  })

  it('정해진 문구 피드백을 AI 문장처럼 표시하지 않는다', () => {
    const view = mount(TutorQuizResult, { props: { quiz, result }, global })
    expect(view.get('[data-test="feedback-source"]').text()).toBe('점수에 따라 정해진 안내 문구입니다.')
    expect(view.text()).not.toContain('AI')
  })
})
