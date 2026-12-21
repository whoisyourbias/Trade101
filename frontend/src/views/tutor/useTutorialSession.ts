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
  const pending = ref(false)
  const fatalError = shallowRef<TutorErrorNotice | null>(null)
  const completion = shallowRef<CompletionResult | null>(null)
  const quizResult = shallowRef<QuizAttemptResult | null>(null)
  const quizError = shallowRef<TutorErrorNotice | null>(null)
  let generation = 0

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

  async function enterStep(index: number) {
    stepIndex.value = index
    lastResult.value = null
    inputError.value = ''
    const stepId = portfolioStepId(steps.value, index)
    if (stepId === null) return
    const current = steps.value[index]
    if (current !== undefined && !isPractice(current) && portfolio.value !== null) return
    const run = generation
    const entered = await getStepPortfolio(tutorialId(), stepId, portfolioRequestActions(validActions.value))
    if (run !== generation) return
    portfolio.value = entered.portfolio
    entryPortfolio.value = entered.portfolio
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
    inputError.value = ''
    try {
      const result = await submitCheckpoint(tutorialId(), checkpointActions(validActions.value, attempt))
      if (run !== generation) return
      validActions.value = applyCheckpointResult(validActions.value, attempt, result.result)
      stepRecords.value = { ...stepRecords.value, [step.id]: [...(stepRecords.value[step.id] ?? []), { action: attempt, result }] }
      lastResult.value = result
      portfolio.value = result.portfolio
    } catch (error) {
      if (run !== generation) return
      const notice = describeTutorError(error, 'checkpoint')
      if (notice.action === 'keepAttempt') inputError.value = notice.message
      else fail(error, 'checkpoint')
    } finally {
      if (run === generation) pending.value = false
    }
  }

  /** 다음 단계로 이동한다. 마지막이면 완료를 요청하고 퀴즈로 넘어간다. */
  async function advance() {
    if (pending.value || !canAdvance.value) return
    const run = generation
    pending.value = true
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
      if (run === generation) fail(error, stepIndex.value + 1 < steps.value.length ? 'checkpoint' : 'completion')
    } finally {
      if (run === generation) pending.value = false
    }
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
    inputError, pending, fatalError, completion, quizResult, quizError, canAdvance, hasProgress,
    start, submit, advance, answerQuiz, dispose,
  }
}

export type TutorialSession = ReturnType<typeof useTutorialSession>
