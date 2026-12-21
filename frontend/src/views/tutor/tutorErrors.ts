import { ApiError } from '@/api/errors'

/** 리포트 발행 조건 미충족 코드. #167이 확정하면 그 값으로 바꾼다. */
export const reportNotEligibleCode = 'TUTOR_REPORT_NOT_ELIGIBLE'

export type TutorErrorContext = 'tutorial' | 'checkpoint' | 'completion' | 'quiz' | 'report'
export type TutorErrorAction = 'login' | 'restart' | 'keepAttempt' | 'home' | 'retry'

export interface TutorErrorNotice {
  action: TutorErrorAction
  message: string
}

const fallbackMessage = '요청을 처리하지 못했습니다. 다시 시도해 주세요.'

/** API 오류를 화면 안내와 다음 동작으로 바꾼다. */
export function describeTutorError(error: unknown, context: TutorErrorContext): TutorErrorNotice {
  if (!(error instanceof ApiError)) return { action: 'retry', message: fallbackMessage }
  if (error.status === 401 || error.code === 'AUTH_REQUIRED') {
    return { action: 'login', message: '로그인이 필요합니다. 다시 로그인해 주세요.' }
  }
  if (error.code === 'TUTOR_ACTION_LOG_INVALID') {
    return { action: 'restart', message: '진행 기록을 확인할 수 없어 처음부터 다시 시작해야 합니다.' }
  }
  if (error.code === 'TUTOR_QUIZ_LOCKED') return { action: 'home', message: '이미 제출한 퀴즈입니다.' }
  if (context === 'report') {
    if (error.code === reportNotEligibleCode) {
      return { action: 'home', message: '튜토리얼을 1개 이상 완료하면 학습 리포트를 만들 수 있어요.' }
    }
    if (error.status !== undefined && error.status >= 500) {
      return { action: 'retry', message: '학습 리포트를 만들지 못했어요. 잠시 뒤 다시 시도해 주세요.' }
    }
  }
  if (error.status === 404 && context === 'tutorial') return { action: 'home', message: '튜토리얼을 찾을 수 없습니다.' }
  if (error.code === 'INVALID_INPUT' && context === 'checkpoint') return { action: 'keepAttempt', message: error.message }
  return { action: 'retry', message: error.message || fallbackMessage }
}
