import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/api/errors'
import { completeTutorial, getStepPortfolio, getTutorial, submitCheckpoint, submitQuiz } from '@/api/tutor'
import type { CheckpointResult, Portfolio, StepResult, TutorAction, TutorialDetail } from '@/types/tutor'
import { useTutorialSession } from '../useTutorialSession'

vi.mock('@/api/tutor', () => ({
  getTutorial: vi.fn<typeof getTutorial>(),
  getStepPortfolio: vi.fn<typeof getStepPortfolio>(),
  submitCheckpoint: vi.fn<typeof submitCheckpoint>(),
  completeTutorial: vi.fn<typeof completeTutorial>(),
  submitQuiz: vi.fn<typeof submitQuiz>(),
}))

const portfolio = (cash: number): Portfolio => ({
  tick: 0, cash, reservedCash: 0, holdings: [], pendingOrders: [], totalPurchaseAmount: 0, totalMarketValue: 0,
  totalUnrealizedPnl: 0, totalReturnRate: 0, realizedPnl: 0, totalAssets: cash,
})

const detail: TutorialDetail = {
  id: 't1', title: '혼합형', area: 'SETTLEMENT',
  scenario: { initialCash: 100000, stocks: [{ symbol: 'AAA', name: '가상전자', prices: [10000] }] },
  steps: [
    { id: 'i1', type: 'INFO', tick: 0, concept: 'c', instruction: '안내' },
    { id: 'a', type: 'ACTION', tick: 0, concept: 'c', instruction: '매수', allowedActions: ['BUY'], guided: true },
    { id: 'b', type: 'ANSWER', tick: 0, concept: 'c', instruction: '이유', guided: false,
      answerSpec: { type: 'CHOICE', choices: [{ id: 'x', text: 'x' }, { id: 'y', text: 'y' }] } },
  ],
}

const buy: TutorAction = { stepId: 'a', action: 'BUY', symbol: 'AAA', orderType: 'MARKET', quantity: 1 }
const right: TutorAction = { stepId: 'b', answer: { type: 'CHOICE', choiceId: 'x' } }
const wrong: TutorAction = { stepId: 'b', answer: { type: 'CHOICE', choiceId: 'y' } }

function result(stepId: string, value: StepResult, attempt = 1): CheckpointResult {
  return { stepId, attempt, result: value, feedback: value, canRetry: value === 'INCORRECT' || value === 'REJECTED', portfolio: portfolio(90000) }
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(getTutorial).mockResolvedValue(detail)
  vi.mocked(getStepPortfolio).mockImplementation(async (_, stepId) => ({ stepId, portfolio: portfolio(100000) }))
})

async function started() {
  const session = useTutorialSession(() => 't1')
  await session.start()
  return session
}

describe('튜토리얼 세션', () => {
  it('첫 안내 단계에서 다음 실습 기준의 빈 기록 잔고를 받는다', async () => {
    const session = await started()
    expect(session.phase.value).toBe('PRACTICE')
    expect(session.currentStep.value?.id).toBe('i1')
    expect(getStepPortfolio).toHaveBeenCalledWith('t1', 'a', [])
    expect(session.canAdvance.value).toBe(true)
  })

  it('안내 단계는 판정 없이 넘어가고 실습은 진입 잔고를 받은 뒤 판정해야 넘어간다', async () => {
    const session = await started()
    await session.advance()
    expect(session.currentStep.value?.id).toBe('a')
    expect(submitCheckpoint).not.toHaveBeenCalled()
    expect(getStepPortfolio).toHaveBeenLastCalledWith('t1', 'a', [])
    expect(session.canAdvance.value).toBe(false)
    await session.advance()
    expect(session.currentStep.value?.id).toBe('a')
  })

  it('실습 진입 때 앞선 기록으로 잔고를 조회하고 끝까지 마치면 완료 후 퀴즈로 간다', async () => {
    vi.mocked(submitCheckpoint)
      .mockResolvedValueOnce(result('a', 'CORRECT'))
      .mockResolvedValueOnce(result('b', 'INCORRECT'))
      .mockResolvedValueOnce(result('b', 'CORRECT', 2))
    const quiz = { completionId: 9, firstTryCorrectCount: 1, exhaustedCount: 0, completedAt: '', quiz: { passScore: 1, questions: [] } }
    vi.mocked(completeTutorial).mockResolvedValue(quiz)
    const session = await started()
    await session.advance()
    await session.submit(buy)
    expect(session.portfolio.value?.cash).toBe(90000)
    await session.advance()
    expect(getStepPortfolio).toHaveBeenLastCalledWith('t1', 'b', [buy])

    await session.submit(wrong)
    expect(session.canAdvance.value).toBe(false)
    await session.submit(right)
    expect(submitCheckpoint).toHaveBeenLastCalledWith('t1', [buy, wrong, right])
    expect(session.stepRecords.value.b?.map((record) => record.result.result)).toEqual(['INCORRECT', 'CORRECT'])

    await session.advance()
    expect(completeTutorial).toHaveBeenCalledWith('t1', [buy, wrong, right])
    expect(session.phase.value).toBe('QUIZ')
    expect(session.completion.value?.completionId).toBe(9)
  })

  it('판정 중에는 다시 제출하지 않는다', async () => {
    let finish!: (value: CheckpointResult) => void
    vi.mocked(submitCheckpoint).mockReturnValueOnce(new Promise((resolve) => { finish = resolve }))
    const session = await started()
    await session.advance()
    const first = session.submit(buy)
    await session.submit(buy)
    expect(submitCheckpoint).toHaveBeenCalledTimes(1)
    finish(result('a', 'CORRECT'))
    await first
  })

  it('거절과 입력 오류는 기록에 남기지 않고 같은 단계에 머문다', async () => {
    vi.mocked(submitCheckpoint)
      .mockResolvedValueOnce(result('a', 'REJECTED'))
      .mockRejectedValueOnce(new ApiError('INVALID_INPUT', '답을 입력해 주세요.', 400))
    const session = await started()
    await session.advance()
    await session.submit(buy)
    expect(session.validActions.value).toEqual([])
    expect(session.lastResult.value?.result).toBe('REJECTED')
    await session.submit(buy)
    expect(session.inputError.value).toBe('답을 입력해 주세요.')
    expect(session.phase.value).toBe('PRACTICE')
    expect(session.validActions.value).toEqual([])
  })

  it('진행 기록 오류는 처음부터 다시 시작하게 하고 다시 시작하면 기록을 비운다', async () => {
    vi.mocked(submitCheckpoint).mockRejectedValueOnce(new ApiError('TUTOR_ACTION_LOG_INVALID', '기록 오류', 400))
    const session = await started()
    await session.advance()
    await session.submit(buy)
    expect(session.phase.value).toBe('ERROR')
    expect(session.fatalError.value?.action).toBe('restart')

    await session.start()
    expect(session.phase.value).toBe('PRACTICE')
    expect(session.validActions.value).toEqual([])
    expect(session.stepIndex.value).toBe(0)
  })

  it('판정이 일시 오류로 실패하면 진행을 유지하고 같은 답으로 다시 시도한다', async () => {
    vi.mocked(submitCheckpoint)
      .mockResolvedValueOnce(result('a', 'CORRECT'))
      .mockRejectedValueOnce(new ApiError('NETWORK_ERROR', '연결할 수 없습니다.'))
      .mockResolvedValueOnce(result('b', 'CORRECT'))
    const session = await started()
    await session.advance()
    await session.submit(buy)
    await session.advance()
    await session.submit(right)
    expect(session.phase.value).toBe('PRACTICE')
    expect(session.retryError.value).toBe('연결할 수 없습니다.')
    expect(session.validActions.value).toEqual([buy])
    expect(session.hasProgress.value).toBe(true)

    await session.retry()
    expect(submitCheckpoint).toHaveBeenLastCalledWith('t1', [buy, right])
    expect(session.retryError.value).toBe('')
    expect(session.validActions.value).toEqual([buy, right])
  })

  it('다음 단계 잔고 조회가 실패하면 지금 단계에 머물고 다시 시도하면 넘어간다', async () => {
    vi.mocked(submitCheckpoint).mockResolvedValueOnce(result('a', 'CORRECT'))
    const session = await started()
    await session.advance()
    await session.submit(buy)
    vi.mocked(getStepPortfolio).mockRejectedValueOnce(new ApiError('INTERNAL_ERROR', '서버 오류', 500))
    await session.advance()
    expect(session.phase.value).toBe('PRACTICE')
    expect(session.currentStep.value?.id).toBe('a')
    expect(session.lastResult.value?.result).toBe('CORRECT')
    expect(session.retryError.value).toBe('서버 오류')

    await session.retry()
    expect(session.currentStep.value?.id).toBe('b')
    expect(session.validActions.value).toEqual([buy])
    expect(session.retryError.value).toBe('')
  })

  it('완료 요청이 실패해도 기록을 유지하고 다시 시도하면 퀴즈로 간다', async () => {
    vi.mocked(submitCheckpoint)
      .mockResolvedValueOnce(result('a', 'CORRECT'))
      .mockResolvedValueOnce(result('b', 'CORRECT'))
    vi.mocked(completeTutorial)
      .mockRejectedValueOnce(new ApiError('INTERNAL_ERROR', '서버 오류', 500))
      .mockResolvedValueOnce({ completionId: 7, firstTryCorrectCount: 2, exhaustedCount: 0, completedAt: '', quiz: { passScore: 1, questions: [] } })
    const session = await started()
    await session.advance()
    await session.submit(buy)
    await session.advance()
    await session.submit(right)
    await session.advance()
    expect(session.phase.value).toBe('PRACTICE')
    expect(session.retryError.value).toBe('서버 오류')

    await session.retry()
    expect(completeTutorial).toHaveBeenLastCalledWith('t1', [buy, right])
    expect(session.phase.value).toBe('QUIZ')
  })

  it('없는 튜토리얼은 홈으로 안내한다', async () => {
    vi.mocked(getTutorial).mockRejectedValueOnce(new ApiError('NOT_FOUND', '없음', 404))
    const session = await started()
    expect(session.fatalError.value).toEqual({ action: 'home', message: '튜토리얼을 찾을 수 없습니다.' })
  })

  it('퀴즈를 제출하면 결과로 넘어가고 잠긴 퀴즈는 안내만 한다', async () => {
    vi.mocked(submitCheckpoint)
      .mockResolvedValueOnce(result('a', 'CORRECT'))
      .mockResolvedValueOnce(result('b', 'CORRECT'))
    vi.mocked(completeTutorial).mockResolvedValue({ completionId: 5, firstTryCorrectCount: 2, exhaustedCount: 0, completedAt: '', quiz: { passScore: 1, questions: [] } })
    const attempt = { attemptId: 1, score: 1, questionCount: 1, passed: true, results: [], finalFeedback: { message: '', reviewConcepts: [], source: 'TEMPLATE' } }
    vi.mocked(submitQuiz)
      .mockRejectedValueOnce(new ApiError('TUTOR_QUIZ_LOCKED', '잠김', 409))
      .mockResolvedValueOnce(attempt)
    const session = await started()
    await session.advance()
    await session.submit(buy)
    await session.advance()
    await session.submit(right)
    await session.advance()
    const answers = [{ questionId: 'q1', choiceId: 'a' }]

    await session.answerQuiz(answers)
    expect(session.phase.value).toBe('QUIZ')
    expect(session.quizError.value).toEqual({ action: 'home', message: '이미 제출한 퀴즈입니다.' })

    await session.answerQuiz(answers)
    expect(submitQuiz).toHaveBeenLastCalledWith(5, answers)
    expect(session.phase.value).toBe('RESULT')
    expect(session.quizResult.value).toEqual(attempt)
  })

  it('진행 중 여부는 유효 기록이 있을 때만 참이다', async () => {
    vi.mocked(submitCheckpoint).mockResolvedValueOnce(result('a', 'CORRECT'))
    const session = await started()
    expect(session.hasProgress.value).toBe(false)
    await session.advance()
    await session.submit(buy)
    expect(session.hasProgress.value).toBe(true)
  })
})
