import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import {
  completeTutorial,
  getStepPortfolio,
  getTutorial,
  submitCheckpoint,
  submitQuiz,
} from '@/api/tutor'
import type { Portfolio, TutorialDetail, TutorialStep } from '@/types/tutor'
import TutorTutorialView from '../TutorTutorialView.vue'

vi.mock('@/api/tutor', () => ({
  getTutorial: vi.fn<typeof getTutorial>(),
  getStepPortfolio: vi.fn<typeof getStepPortfolio>(),
  submitCheckpoint: vi.fn<typeof submitCheckpoint>(),
  completeTutorial: vi.fn<typeof completeTutorial>(),
  submitQuiz: vi.fn<typeof submitQuiz>(),
}))

const portfolio: Portfolio = {
  tick: 0,
  cash: 100000,
  reservedCash: 0,
  holdings: [],
  pendingOrders: [],
  totalPurchaseAmount: 0,
  totalMarketValue: 0,
  totalUnrealizedPnl: 0,
  totalReturnRate: 0,
  realizedPnl: 0,
  totalAssets: 100000,
}
const info: TutorialStep = { id: 'i', type: 'INFO', tick: 0, concept: 'c', instruction: '안내' }
const choice: TutorialStep = {
  ...info,
  id: 'a',
  type: 'ANSWER',
  instruction: '보기 선택',
  answerSpec: {
    type: 'CHOICE',
    choices: [
      { id: 'x', text: '보기 1' },
      { id: 'y', text: '보기 2' },
    ],
  },
}
const order: TutorialStep = {
  ...info,
  id: 'b',
  type: 'ACTION',
  instruction: '매수',
  allowedActions: ['BUY'],
}
const detail: TutorialDetail = {
  id: 'tutorial-2-4',
  title: '주문과 수량',
  area: 'ORDER',
  steps: [choice, order],
  scenario: { initialCash: 100000, stocks: [{ symbol: 'AAA', name: '가상전자', prices: [10000] }] },
}
const enter = '[data-test=enter-practice]'
const play = '.controls button'
const advance = '[data-test=advance]'

afterEach(() => {
  vi.restoreAllMocks()
})
enableAutoUnmount(afterEach)
beforeEach(() => {
  vi.resetAllMocks()
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue()
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {})
  vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(() => {})
  vi.mocked(getStepPortfolio).mockImplementation(async (_, stepId) => ({ stepId, portfolio }))
  vi.mocked(submitCheckpoint).mockResolvedValue({
    stepId: choice.id,
    result: 'CORRECT',
    feedback: '판정 결과',
    canRetry: false,
    attempt: 1,
    portfolio,
  })
})

async function lesson(data = detail) {
  vi.mocked(getTutorial).mockResolvedValue(data)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/tutor', name: 'tutor-home', component: { template: '<div />' } },
      {
        path: '/tutor/tutorials/:tutorialId',
        name: 'tutor-tutorial',
        component: TutorTutorialView,
      },
    ],
  })
  await router.push('/tutor/tutorials/' + data.id)
  const view = mount(RouterView, { attachTo: document.body, global: { plugins: [router] } })
  await flushPromises()
  return { view, router }
}

function expectNoSubmission() {
  expect(submitCheckpoint).not.toHaveBeenCalled()
  expect(completeTutorial).not.toHaveBeenCalled()
  expect(submitQuiz).not.toHaveBeenCalled()
}

describe('첫 실습 개념 영상', () => {
  it('영상이 없으면 바로 실습을 열고 다른 수업에 들어가면 해당 수업 영상을 연다', async () => {
    const { view, router } = await lesson({ ...detail, id: 'tutorial-new' })
    expect(view.find('video').exists()).toBe(false)
    expect(view.find('.replay').exists()).toBe(false)
    expect(view.get('.board').isVisible()).toBe(true)
    vi.mocked(getTutorial).mockResolvedValue(detail)
    await router.push('/tutor/tutorials/' + detail.id)
    await flushPromises()
    expect(view.get('video').attributes('aria-label')).toBe('주문과 수량 개념 영상')
    expect(view.get('track').attributes('srclang')).toBe('ko')
    expect(view.get('.time').text()).toContain('1:05')
    expect(view.get('.board').isVisible()).toBe(false)
    expect(HTMLMediaElement.prototype.play).not.toHaveBeenCalled()
    expectNoSubmission()
  })

  it('첫 안내는 먼저 보여 주고 실습으로 진입할 때만 영상을 연다', async () => {
    const { view } = await lesson({ ...detail, steps: [info, choice, order] })
    expect(view.find('video').exists()).toBe(false)
    await view.get(advance).trigger('click')
    await flushPromises()
    expect(view.get('video').isVisible()).toBe(true)
    await view.get(enter).trigger('click')
    await flushPromises()
    expect(document.activeElement).toBe(view.get('#step-instruction').element)
    expect(view.get('[data-test=progress]').text()).toContain('2 / 3')
    expectNoSubmission()
    await view.get('[data-choice=x]').setValue(true)
    await view.get('.work form').trigger('submit')
    await flushPromises()
    await view.get(advance).trigger('click')
    await flushPromises()
    expect(view.get('[data-test=progress]').text()).toContain('3 / 3')
    expect(view.get('video').isVisible()).toBe(false)
    expect(submitCheckpoint).toHaveBeenCalledTimes(1)
  })

  it('자막 문장을 눌러 이동하고 자동 스크롤을 꺼도 현재 문장을 표시한다', async () => {
    const { view } = await lesson()
    const track = view.get('track')
    Object.defineProperty(track.element, 'track', {
      value: {
        cues: [
          { startTime: 0, text: '시작' },
          { startTime: 4.39, text: '두 번째 문장' },
        ],
      },
    })
    await track.trigger('load')
    await view.get('[role=switch]').trigger('click')
    expect(view.get('[role=switch]').attributes('aria-checked')).toBe('false')
    await view.get('.lines button:last-child').trigger('click')
    const video = view.get('video').element
    expect(video.currentTime).toBe(4.39)
    expect(video.play).toHaveBeenCalledOnce()
    expect(view.get('[aria-current=true]').text()).toContain('두 번째 문장')
    await view.get('.restart').trigger('click')
    expect(video.currentTime).toBe(0)
    expectNoSubmission()
  })

  it.each(['play', 'ended', 'error'])(
    '%s 상태에서도 실습 진입과 다시 보기는 별도 요청을 만들지 않는다',
    async (event) => {
      const { view } = await lesson()
      const video = view.get('video')
      await video.trigger(event)
      await view.get(enter).trigger('click')
      await flushPromises()
      expect(video.element.pause).toHaveBeenCalled()
      await view.get('[data-choice=y]').setValue(true)
      await view.get('.replay').trigger('click')
      await flushPromises()
      expect(document.activeElement).toBe(view.get(play).element)
      await view.get(play).trigger('keydown', { key: 'Escape' })
      await flushPromises()
      expect(document.activeElement).toBe(view.get('.replay').element)
      expect(view.get<HTMLInputElement>('[data-choice=y]').element.checked).toBe(true)
      expect(getStepPortfolio).toHaveBeenCalledOnce()
      expectNoSubmission()
    },
  )

  it('재생 실패 시 다시 시도하고 자막 오류가 있어도 실습할 수 있다', async () => {
    vi.mocked(HTMLMediaElement.prototype.play).mockRejectedValueOnce(new Error('offline'))
    const { view } = await lesson()
    await view.get('track').trigger('error')
    await view.get(play).trigger('click')
    await flushPromises()
    expect(view.get('aside').text()).toContain('자막 목록을 불러오지 못했어요')
    await view.get('[role=alert] button').trigger('click')
    await flushPromises()
    expect(HTMLMediaElement.prototype.load).toHaveBeenCalledOnce()
    expect(HTMLMediaElement.prototype.play).toHaveBeenCalledTimes(2)
    expect(view.find('[role=alert]').exists()).toBe(false)
    await view.get(enter).trigger('click')
    expect(view.get('.board').isVisible()).toBe(true)
    expectNoSubmission()
  })

  it('다시 보기 전후 주문 입력과 주문 확인 화면을 그대로 둔다', async () => {
    const { view } = await lesson({ ...detail, steps: [order] })
    await view.get(enter).trigger('click')
    await view.get('[data-action=BUY]').trigger('click')
    await view.get('[data-order-type=MARKET]').trigger('click')
    await view.get('[data-test=quantity]').setValue('5')
    await view.get('.replay').trigger('click')
    await view.get(enter).trigger('click')
    expect(view.get<HTMLInputElement>('[data-test=quantity]').element.value).toBe('5')
    await view.get('.work form').trigger('submit')
    const summary = view.get('[data-test=confirmation]').text()
    await view.get('.replay').trigger('click')
    await view.get(enter).trigger('click')
    expect(view.get('[data-test=confirmation]').text()).toBe(summary)
    expectNoSubmission()
  })

  it('다시 보기를 닫아도 피드백을 유지하고 완료한 뒤 퀴즈에는 영상을 표시하지 않는다', async () => {
    vi.mocked(completeTutorial).mockResolvedValue({
      completionId: 1,
      firstTryCorrectCount: 1,
      exhaustedCount: 0,
      completedAt: '',
      quiz: { passScore: 1, questions: [] },
    })
    const { view } = await lesson({ ...detail, steps: [choice] })
    await view.get(enter).trigger('click')
    await view.get('[data-choice=x]').setValue(true)
    await view.get('.work form').trigger('submit')
    await flushPromises()
    await view.get('.replay').trigger('click')
    await view.get(enter).trigger('click')
    expect(view.get('[data-test=feedback]').text()).toContain('판정 결과')
    expect(submitCheckpoint).toHaveBeenCalledOnce()
    expect(completeTutorial).not.toHaveBeenCalled()
    await view.get(advance).trigger('click')
    await flushPromises()
    expect(view.get('[data-test=submit-quiz]').isVisible()).toBe(true)
    expect(view.find('video').exists()).toBe(false)
    expect(view.find('.replay').exists()).toBe(false)
    expect(completeTutorial).toHaveBeenCalledWith(detail.id, [
      { stepId: 'a', answer: { type: 'CHOICE', choiceId: 'x' } },
    ])
    expect(submitQuiz).not.toHaveBeenCalled()
  })
})
