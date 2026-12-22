import { computed, ref, shallowRef } from 'vue'
import { completeTutorial, getStepPortfolio, getTutorial, submitCheckpoint, submitQuiz } from '@/api/tutor'
import type {
  CheckpointResult, CompletionResult, Portfolio, QuizAnswer, QuizAttemptResult, TutorAction, TutorialDetail,
} from '@/types/tutor'
import {
  applyCheckpointResult, checkpointActions, isPractice, isStepFinished, portfolioRequestActions, portfolioStepId,
} from './tutorActions'
import { describeTutorError, type TutorErrorNotice } from './tutorErrors'

export type TutorialPhase = 'LOADING' | 'PRACTICE' | 'QUIZ' | 'RESULT' | 'ERROR'

export interface StepAttempt {
  action: TutorAction
  result: CheckpointResult
}

/** 튜토리얼 한 회차의 진행 상태와 API 호출 순서를 관리한다. */
export function useTutorialSession(tutorialId: () => string) {
  const phase = ref<TutorialPhase>('LOADING')
  const detail = shallowRef<TutorialDetail | null>(null)
  const stepIndex = ref(0)
  const validActions = shallowRef<TutorAction[]>([])
  const portfolio = shallowRef<Portfolio | null>(null)
  /** 현재 단계 진입 시점 잔고. 회원 계좌 자료는 재시도에도 이 값을 쓴다. */
  const entryPortfolio = shallowRef<Portfolio | null>(null)
  const stepRecords = ref<Record<string, StepAttempt[]>>({})
  const lastResult = shallowRef<CheckpointResult | null>(null)
  const inputError = ref('')
  /** 네트워크 오류처럼 진행을 유지한 채 다시 시도할 수 있는 실패 안내 */
  const retryError = ref('')
  const pending = ref(false)
  const fatalError = shallowRef<TutorErrorNotice | null>(null)
  const completion = shallowRef<CompletionResult | null>(null)
  const quizResult = shallowRef<QuizAttemptResult | null>(null)
  const quizError = shallowRef<TutorErrorNotice | null>(null)
  let generation = 0
  let failedRequest: (() => Promise<void>) | undefined

  const steps = computed(() => detail.value?.steps ?? [])
  const currentStep = computed(() => steps.value[stepIndex.value] ?? null)
  /** 현재 단계를 마쳐 다음으로 넘어갈 수 있다. 안내 단계는 바로 넘어간다. */
  const canAdvance = computed(() => {
    const step = currentStep.value
    if (step === null) return false
    if (!isPractice(step)) return true
    return lastResult.value !== null && isStepFinished(lastResult.value.result)
  })
  const hasProgress = computed(() => phase.value === 'PRACTICE' && validActions.value.length > 0)

  function fail(error: unknown, context: Parameters<typeof describeTutorError>[1]) {
    fatalError.value = describeTutorError(error, context)
    phase.value = 'ERROR'
  }

  /** 일시 오류면 기록과 현재 단계를 그대로 두고, 진행할 수 없는 오류만 화면 전체 오류로 바꾼다. */
  function failRequest(error: unknown, context: Parameters<typeof describeTutorError>[1], request: () => Promise<void>) {
    const notice = describeTutorError(error, context)
    if (notice.action === 'keepAttempt') inputError.value = notice.message
    else if (notice.action === 'retry') {
      retryError.value = notice.message
      failedRequest = request
    } else fail(error, context)
  }

  function clearRequestErrors() {
    inputError.value = ''
    retryError.value = ''
    failedRequest = undefined
  }

  /** 진입 잔고를 받은 뒤에 단계를 옮긴다. 조회가 실패하면 이전 단계에 머문다. */
  async function enterStep(index: number) {
    const stepId = portfolioStepId(steps.value, index)
    const current = steps.value[index]
    const keepsPortfolio = current !== undefined && !isPractice(current) && portfolio.value !== null
    if (stepId !== null && !keepsPortfolio) {
      const run = generation
      const entered = await getStepPortfolio(tutorialId(), stepId, portfolioRequestActions(validActions.value))
      if (run !== generation) return
      portfolio.value = entered.portfolio
      entryPortfolio.value = entered.portfolio
    }
    stepIndex.value = index
    lastResult.value = null
  }

  async function start() {
    const run = ++generation
    phase.value = 'LOADING'
    detail.value = null
    validActions.value = []
    portfolio.value = null
    entryPortfolio.value = null
    stepRecords.value = {}
    completion.value = null
    quizResult.value = null
    quizError.value = null
    fatalError.value = null
    clearRequestErrors()
    pending.value = true
    try {
      const loaded = await getTutorial(tutorialId())
      if (run !== generation) return
      detail.value = loaded
      await enterStep(0)
      if (run !== generation) return
      phase.value = 'PRACTICE'
    } catch (error) {
      if (run === generation) fail(error, 'tutorial')
    } finally {
      if (run === generation) pending.value = false
    }
  }

  /** 현재 실습에 주문·관망 또는 답변을 제출한다. */
  async function submit(attempt: TutorAction) {
    const step = currentStep.value
    if (pending.value || step === null || !isPractice(step) || canAdvance.value) return
    const run = generation
    pending.value = true
    clearRequestErrors()
    try {
      const result = await submitCheckpoint(tutorialId(), checkpointActions(validActions.value, attempt))
      if (run !== generation) return
      validActions.value = applyCheckpointResult(validActions.value, attempt, result.result)
      stepRecords.value = { ...stepRecords.value, [step.id]: [...(stepRecords.value[step.id] ?? []), { action: attempt, result }] }
      lastResult.value = result
      portfolio.value = result.portfolio
    } catch (error) {
      if (run === generation) failRequest(error, 'checkpoint', () => submit(attempt))
    } finally {
      if (run === generation) pending.value = false
    }
  }

  /** 다음 단계로 이동한다. 마지막이면 완료를 요청하고 퀴즈로 넘어간다. */
  async function advance() {
    if (pending.value || !canAdvance.value) return
    const run = generation
    pending.value = true
    clearRequestErrors()
    try {
      if (stepIndex.value + 1 < steps.value.length) {
        await enterStep(stepIndex.value + 1)
      } else {
        const completed = await completeTutorial(tutorialId(), validActions.value)
        if (run !== generation) return
        completion.value = completed
        phase.value = 'QUIZ'
      }
    } catch (error) {
      if (run === generation) failRequest(error, 'completion', advance)
    } finally {
      if (run === generation) pending.value = false
    }
  }

  /** 일시 오류로 실패한 마지막 요청을 다시 보낸다. */
  async function retry() {
    await failedRequest?.()
  }

  async function answerQuiz(answers: QuizAnswer[]) {
    const completed = completion.value
    if (pending.value || completed === null || phase.value !== 'QUIZ') return
    const run = generation
    pending.value = true
    quizError.value = null
    try {
      const result = await submitQuiz(completed.completionId, answers)
      if (run !== generation) return
      quizResult.value = result
      phase.value = 'RESULT'
    } catch (error) {
      if (run !== generation) return
      const notice = describeTutorError(error, 'quiz')
      if (notice.action === 'login') fail(error, 'quiz')
      else quizError.value = notice
    } finally {
      if (run === generation) pending.value = false
    }
  }

  function dispose() {
    generation++
  }

  return {
    phase, detail, steps, stepIndex, currentStep, validActions, portfolio, entryPortfolio, stepRecords, lastResult,
    inputError, retryError, pending, fatalError, completion, quizResult, quizError, canAdvance, hasProgress,
    start, submit, advance, retry, answerQuiz, dispose,
  }
}

export type TutorialSession = ReturnType<typeof useTutorialSession>
