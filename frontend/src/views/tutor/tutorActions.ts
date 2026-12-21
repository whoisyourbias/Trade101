import type { StepResult, TutorAction, TutorialStep } from '@/types/tutor'

/** INFO를 뺀 ACTION·ANSWER 단계만 판정 대상이다. */
export function isPractice(step: TutorialStep): boolean {
  return step.type !== 'INFO'
}

/** 단계 진입 잔고 요청에는 앞선 실습을 끝낸 유효 기록만 보낸다. */
export function portfolioRequestActions(validActions: readonly TutorAction[]): TutorAction[] {
  return [...validActions]
}

/** 판정 요청에는 처음부터 이번 시도까지의 기록을 보낸다. 서버는 마지막 원소를 판정한다. */
export function checkpointActions(validActions: readonly TutorAction[], attempt: TutorAction): TutorAction[] {
  return [...validActions, attempt]
}

/**
 * 판정 결과를 다음 요청용 유효 기록에 반영한다.
 * 거절된 주문은 빼고, 정답·오답·소진은 모두 남긴다.
 */
export function applyCheckpointResult(
  validActions: readonly TutorAction[], attempt: TutorAction, result: StepResult,
): TutorAction[] {
  return result === 'REJECTED' ? [...validActions] : [...validActions, attempt]
}

/** 정답이거나 소진되면 그 단계를 마친다. */
export function isStepFinished(result: StepResult): boolean {
  return result === 'CORRECT' || result === 'EXHAUSTED'
}

/** 지정한 위치 뒤에 남은 실습이 없으면 참이다. */
export function isLastPractice(steps: readonly TutorialStep[], index: number): boolean {
  return steps.slice(index + 1).every((step) => !isPractice(step))
}

/** 진입 잔고를 조회할 단계. 실습이면 그 단계, 안내면 다음 실습이다. */
export function portfolioStepId(steps: readonly TutorialStep[], index: number): string | null {
  return steps.slice(index).find(isPractice)?.id ?? null
}
