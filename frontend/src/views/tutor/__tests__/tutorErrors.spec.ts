import { describe, expect, it } from 'vitest'
import { ApiError } from '@/api/errors'
import { describeTutorError, reportNotEligibleCode } from '../tutorErrors'

describe('튜터 오류 안내', () => {
  it.each([
    [new ApiError('AUTH_REQUIRED', '로그인', 401), 'tutorial', 'login', '로그인이 필요합니다. 다시 로그인해 주세요.'],
    [new ApiError('TUTOR_ACTION_LOG_INVALID', '기록 오류', 400), 'checkpoint', 'restart', '진행 기록을 확인할 수 없어 처음부터 다시 시작해야 합니다.'],
    [new ApiError('NOT_FOUND', '없음', 404), 'tutorial', 'home', '튜토리얼을 찾을 수 없습니다.'],
    [new ApiError('TUTOR_QUIZ_LOCKED', '잠김', 409), 'quiz', 'home', '이미 제출한 퀴즈입니다.'],
    [new ApiError(reportNotEligibleCode, '미충족', 400), 'report', 'home', '튜토리얼을 1개 이상 완료하면 학습 리포트를 만들 수 있어요.'],
    [new ApiError('INTERNAL_ERROR', '서버 오류', 500), 'report', 'retry', '학습 리포트를 만들지 못했어요. 잠시 뒤 다시 시도해 주세요.'],
  ] as const)('%s는 %s 상황에서 %s 안내를 준다', (error, context, action, message) => {
    expect(describeTutorError(error, context)).toEqual({ action, message })
  })

  it('판정의 입력 오류는 서버 문구를 그대로 쓰고 시도를 유지한다', () => {
    const error = new ApiError('INVALID_INPUT', '문항에 표시된 단위로 입력해 주세요.', 400)
    expect(describeTutorError(error, 'checkpoint')).toEqual({ action: 'keepAttempt', message: '문항에 표시된 단위로 입력해 주세요.' })
  })

  it('네트워크와 알 수 없는 오류는 문구를 그대로 쓰고 다시 시도하게 한다', () => {
    expect(describeTutorError(new ApiError('NETWORK_ERROR', '서버에 연결할 수 없습니다.'), 'tutorial'))
      .toEqual({ action: 'retry', message: '서버에 연결할 수 없습니다.' })
    expect(describeTutorError(new Error('boom'), 'quiz')).toEqual({ action: 'retry', message: '요청을 처리하지 못했습니다. 다시 시도해 주세요.' })
  })
})
