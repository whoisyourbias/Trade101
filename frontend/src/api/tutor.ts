import { protectedChange } from './auth'
import { http, unwrapResponse } from './http'
import type { ApiResponse } from '@/types/api'
import type {
  CheckpointResult, CompletionResult, QuizAnswer, QuizAttemptResult, StepPortfolio, TutorAction, TutorialDetail,
} from '@/types/tutor'

function tutorialPath(tutorialId: string) {
  return `/me/tutor/tutorials/${encodeURIComponent(tutorialId)}`
}

export async function getTutorial(tutorialId: string, signal?: AbortSignal) {
  const { data } = await http.get<ApiResponse<TutorialDetail>>(tutorialPath(tutorialId), { signal })
  return unwrapResponse(data)
}

/** 단계 진입 시점까지 대기 주문 체결을 반영한 잔고. actions는 앞선 실습을 끝낸 기록이다. */
export function getStepPortfolio(tutorialId: string, stepId: string, actions: TutorAction[]) {
  return protectedChange<StepPortfolio>('post', `${tutorialPath(tutorialId)}/portfolio`, { stepId, actions })
}

/** 처음부터 이번 시도까지의 기록으로 마지막 원소를 판정한다. */
export function submitCheckpoint(tutorialId: string, actions: TutorAction[]) {
  return protectedChange<CheckpointResult>('post', `${tutorialPath(tutorialId)}/checkpoints`, { actions })
}

export function completeTutorial(tutorialId: string, actions: TutorAction[]) {
  return protectedChange<CompletionResult>('post', `${tutorialPath(tutorialId)}/completions`, { actions })
}

export function submitQuiz(completionId: number, answers: QuizAnswer[]) {
  return protectedChange<QuizAttemptResult>(
    'post', `/me/tutor/tutorial-completions/${completionId}/quiz-attempt`, { answers },
  )
}
