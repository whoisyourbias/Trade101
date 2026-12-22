import { afterEach, describe, expect, it, vi } from 'vitest'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { http } from '../http'
import { resetCsrf } from '../auth'
import {
  completeTutorial, generateReport, getLatestReport, getStepPortfolio, getTutorHome, getTutorial, reportTimeoutMs, submitCheckpoint, submitQuiz,
} from '../tutor'
import type { TutorAction } from '@/types/tutor'

const originalAdapter = http.defaults.adapter
const proof = { token: 'csrf', headerName: 'X-CSRF-TOKEN' }
const success = (data: unknown) => ({ success: true, data, error: null })
const actions: TutorAction[] = [
  { stepId: 'a', action: 'BUY', symbol: 'AAA', orderType: 'LIMIT', quantity: 4, limitPrice: 9500 },
  { stepId: 'b', answer: { type: 'CHOICE', choiceId: 'cash-reserved' } },
]

afterEach(() => {
  resetCsrf()
  http.defaults.adapter = originalAdapter
  vi.restoreAllMocks()
})

function respondWith(data: unknown) {
  const adapter = vi.fn<AxiosAdapter>(async (config) => ({
    data: success(config.url === '/auth/csrf' ? proof : data),
    status: 200, statusText: 'OK', headers: {}, config,
  }))
  http.defaults.adapter = adapter
  return adapter
}

function lastRequest(adapter: ReturnType<typeof respondWith>): InternalAxiosRequestConfig {
  const config = adapter.mock.lastCall?.[0]
  if (config === undefined) throw new Error('요청이 없습니다.')
  return config
}

function failWith(status: number, code: string, message = '오류') {
  http.defaults.adapter = async (config) => {
    if (config.url === '/auth/csrf') {
      return { data: success(proof), status: 200, statusText: 'OK', headers: {}, config }
    }
    throw new AxiosError('failed', 'ERR_BAD_REQUEST', config, undefined, {
      config, status, statusText: '', headers: {},
      data: { success: false, data: null, error: { code, message } },
    })
  }
}

describe('튜터 홈 API', () => {
  it('필터 매개변수 없이 전체 목록을 조회한다', async () => {
    const home = { areas: [{ area: 'BASIC', tutorials: [] }] }
    const adapter = respondWith(home)
    await expect(getTutorHome()).resolves.toEqual(home)
    expect(http.getUri(lastRequest(adapter))).toBe('/api/me/tutor/home')
  })
})

describe('튜토리얼 진행 API', () => {
  it('상세는 튜토리얼 경로를 인코딩해 조회한다', async () => {
    const adapter = respondWith({ id: 'tutorial-01' })
    await expect(getTutorial('tutorial 01')).resolves.toEqual({ id: 'tutorial-01' })
    expect(http.getUri(lastRequest(adapter))).toBe('/api/me/tutor/tutorials/tutorial%2001')
  })

  it.each([
    ['portfolio', () => getStepPortfolio('t1', 's2', actions), { stepId: 's2', actions }],
    ['checkpoints', () => submitCheckpoint('t1', actions), { actions }],
    ['completions', () => completeTutorial('t1', actions), { actions }],
  ] as const)('%s 요청은 CSRF 헤더와 기록을 보낸다', async (path, call, body) => {
    const adapter = respondWith({ ok: true })
    await call()
    const request = lastRequest(adapter)
    expect(request.url).toBe(`/me/tutor/tutorials/t1/${path}`)
    expect(request.method).toBe('post')
    expect(request.headers['X-CSRF-TOKEN']).toBe('csrf')
    expect(JSON.parse(String(request.data))).toEqual(body)
  })

  it('거절된 주문도 200 판정 결과로 돌려준다', async () => {
    const rejected = { stepId: 'a', attempt: 1, result: 'REJECTED', feedback: '현금이 부족해요.', canRetry: true }
    respondWith(rejected)
    await expect(submitCheckpoint('t1', actions)).resolves.toEqual(rejected)
  })

  it('퀴즈 답안을 완료 회차 경로로 제출한다', async () => {
    const adapter = respondWith({ score: 2 })
    const answers = [{ questionId: 'q1', choiceId: 'c1' }]
    await submitQuiz(7, answers)
    const request = lastRequest(adapter)
    expect(request.url).toBe('/me/tutor/tutorial-completions/7/quiz-attempt')
    expect(JSON.parse(String(request.data))).toEqual({ answers })
  })

  it.each([
    [400, 'INVALID_INPUT', () => submitCheckpoint('t1', actions)],
    [400, 'TUTOR_ACTION_LOG_INVALID', () => completeTutorial('t1', actions)],
    [404, 'NOT_FOUND', () => getTutorial('missing')],
    [409, 'TUTOR_QUIZ_LOCKED', () => submitQuiz(7, [])],
  ] as const)('%i %s 오류를 ApiError로 바꾼다', async (status, code, call) => {
    failWith(status, code, '답을 입력해 주세요.')
    await expect(call()).rejects.toMatchObject({ name: 'ApiError', status, code, message: '답을 입력해 주세요.' })
  })
})

describe('학습 리포트 API', () => {
  it('생성은 CSRF와 긴 타임아웃, 취소 신호를 함께 보낸다', async () => {
    const adapter = respondWith({ generatedAt: 'now' })
    const signal = new AbortController().signal
    await expect(generateReport(signal)).resolves.toEqual({ generatedAt: 'now' })
    const request = lastRequest(adapter)
    expect(request.url).toBe('/me/tutor/reports')
    expect(request.method).toBe('post')
    expect(request.headers['X-CSRF-TOKEN']).toBe('csrf')
    expect(request.timeout).toBe(reportTimeoutMs)
    expect(request.signal).toBe(signal)
  })

  it('마지막 리포트가 없으면 null을 돌려주고 다른 오류는 그대로 전달한다', async () => {
    failWith(404, 'NOT_FOUND')
    await expect(getLatestReport()).resolves.toBeNull()
    failWith(500, 'INTERNAL_ERROR')
    await expect(getLatestReport()).rejects.toMatchObject({ status: 500 })
  })
})
