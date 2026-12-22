import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/api/errors'
import { generateReport, getLatestReport } from '@/api/tutor'
import type { LearningEvaluation, LearningReport } from '@/types/tutor'
import TutorReportEvaluation from '../TutorReportEvaluation.vue'
import TutorReportView from '../TutorReportView.vue'
import { reportNotEligibleCode } from '../tutorErrors'

const replace = vi.fn<(location: object) => Promise<void>>()
vi.mock('vue-router', async (original) => ({ ...(await original<typeof import('vue-router')>()), useRouter: () => ({ replace }) }))
vi.mock('@/api/tutor', () => ({
  generateReport: vi.fn<typeof generateReport>(),
  getLatestReport: vi.fn<typeof getLatestReport>(),
}))

/** #172 출력 예시를 줄인 픽스처. 평가 대상 없음 개념과 평가 전 정답률을 함께 둔다. */
const evaluation: LearningEvaluation = {
  overallProgressPercent: 100,
  overallFirstTryAccuracy: null,
  overallRetrySuccessRate: null,
  areas: [
    { area: 'BASIC', progressPercent: 100, conceptIds: ['buy-and-sell', 'stock-price'] },
    { area: 'CHART', progressPercent: null, conceptIds: ['candle'] },
  ],
  concepts: [
    { conceptId: 'buy-and-sell', area: 'BASIC', progress: { numerator: 4, denominator: 4, percent: 100 },
      finalAccuracy: { numerator: 2, denominator: 3, percent: 67 }, status: 'IN_PROGRESS', reasons: ['FINAL_ACCURACY_NOT_PERFECT'],
      judgedIndependentItemCount: 3, correctQuizCount: 1, firstTryAccuracy: null, retrySuccessRate: null },
    { conceptId: 'stock-price', area: 'BASIC', progress: { numerator: 2, denominator: 2, percent: 100 },
      finalAccuracy: null, status: 'IN_PROGRESS', reasons: ['INSUFFICIENT_INDEPENDENT_ITEMS', 'NO_CORRECT_QUIZ'],
      judgedIndependentItemCount: 0, correctQuizCount: 0, firstTryAccuracy: null, retrySuccessRate: null },
    { conceptId: 'candle', area: 'CHART', progress: null, finalAccuracy: null, status: 'NOT_STARTED', reasons: ['NO_EVALUATION_ITEMS'],
      judgedIndependentItemCount: 0, correctQuizCount: 0, firstTryAccuracy: null, retrySuccessRate: null },
  ],
}

const report: LearningReport = {
  generatedAt: '2026-12-22T09:00:00Z',
  evaluation,
  conceptNames: { 'buy-and-sell': '매수와 매도' },
  sections: [{ key: 'SUMMARY', title: '종합 평가', body: '주문 방식을 스스로 고를 수 있어요.' }],
}

const global = { stubs: { RouterLink: RouterLinkStub } }

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(getLatestReport).mockResolvedValue(null)
})

describe('리포트 평가 표시', () => {
  it('서버 percent를 그대로 쓰고 평가 대상 없음·평가 전을 0%와 구분한다', () => {
    const view = mount(TutorReportEvaluation, { props: { evaluation, conceptNames: report.conceptNames } })
    expect(view.get('[data-test="overall"]').text()).toContain('100%')
    expect(view.get('[data-test="unassessed"]').text()).toContain('개념 1개')
    expect(view.get('[data-area="CHART"]').text()).toContain('평가 대상 없음')
    expect(view.get('[data-concept="buy-and-sell"]').text()).toContain('매수와 매도')
    expect(view.get('[data-concept="buy-and-sell"] [data-test="accuracy"]').text()).toBe('67% (2/3)')
    expect(view.get('[data-concept="stock-price"] [data-test="accuracy"]').text()).toBe('평가 전')
    expect(view.get('[data-concept="candle"] [data-test="progress"]').text()).toBe('평가 대상 없음')
    expect(view.get('[data-concept="candle"]').text()).toContain('미학습')
    expect(view.get('[data-concept="stock-price"] [data-test="reasons"]').text())
      .toBe('혼자 푼 평가 문항이 3개보다 적어요 · 맞힌 완료 퀴즈가 아직 없어요')
    expect(view.get('[data-concept="candle"] [data-test="reasons"]').text()).toBe('평가할 문항이 아직 없어요')
  })
})

describe('리포트 화면', () => {
  it('들어가기만 해서는 생성하지 않는다', async () => {
    const view = mount(TutorReportView, { global })
    await flushPromises()
    expect(generateReport).not.toHaveBeenCalled()
    expect(view.find('[data-test="idle"]').exists()).toBe(true)
  })

  it('이전 리포트가 있으면 기준 시각과 함께 보여 준다', async () => {
    vi.mocked(getLatestReport).mockResolvedValue(report)
    const view = mount(TutorReportView, { global })
    await flushPromises()
    expect(view.find('[data-test="generated-at"]').exists()).toBe(true)
    expect(view.get('[data-test="generate"]').text()).toBe('최신 기록으로 다시 만들기')
  })

  it('생성 중에는 다시 요청할 수 없고 성공하면 리포트 문장과 평가를 보여 준다', async () => {
    let finish!: (value: LearningReport) => void
    vi.mocked(generateReport).mockReturnValue(new Promise((resolve) => { finish = resolve }))
    const view = mount(TutorReportView, { global })
    await flushPromises()
    await view.get('[data-test="generate"]').trigger('click')
    expect(view.find('[data-test="generating"]').exists()).toBe(true)
    expect(view.get('[data-test="generate"]').attributes('disabled')).toBeDefined()
    await view.get('[data-test="generate"]').trigger('click')
    expect(generateReport).toHaveBeenCalledTimes(1)

    finish(report)
    await flushPromises()
    expect(view.get('[data-section="SUMMARY"]').text()).toContain('주문 방식을 스스로 고를 수 있어요.')
    expect(view.find('[data-test="overall"]').exists()).toBe(true)
    expect(view.text()).not.toMatch(/추천|다음 튜토리얼|순위/)
  })

  it.each([
    [new ApiError(reportNotEligibleCode, '미충족', 400), 'not-eligible', '튜토리얼을 1개 이상 완료하면'],
    [new ApiError('INTERNAL_ERROR', '실패', 500), 'failed', '학습 리포트를 만들지 못했어요'],
  ] as const)('%s이면 리포트 내용 없이 안내만 보여 준다', async (error, testId, text) => {
    vi.mocked(getLatestReport).mockResolvedValue(report)
    vi.mocked(generateReport).mockRejectedValue(error)
    const view = mount(TutorReportView, { global })
    await flushPromises()
    await view.get('[data-test="generate"]').trigger('click')
    await flushPromises()
    expect(view.get(`[data-test="${testId}"]`).text()).toContain(text)
    expect(view.find('[data-section]').exists()).toBe(false)
    expect(view.find('[data-test="overall"]').exists()).toBe(false)
    expect(view.get('[data-test="generate"]').attributes('disabled')).toBeUndefined()
  })

  it('화면을 떠나면 생성 요청을 취소하고 오류를 띄우지 않는다', async () => {
    let signal: AbortSignal | undefined
    vi.mocked(generateReport).mockImplementation((received) => {
      signal = received
      return new Promise((_, reject) => received?.addEventListener('abort', () => reject(new ApiError('CANCELED', '취소'))))
    })
    const view = mount(TutorReportView, { global })
    await flushPromises()
    await view.get('[data-test="generate"]').trigger('click')
    view.unmount()
    await flushPromises()
    expect(signal?.aborted).toBe(true)
  })

  it('세션이 없으면 로그인으로 보낸다', async () => {
    vi.mocked(generateReport).mockRejectedValue(new ApiError('AUTH_REQUIRED', '로그인', 401))
    const view = mount(TutorReportView, { global })
    await flushPromises()
    await view.get('[data-test="generate"]').trigger('click')
    await flushPromises()
    expect(replace).toHaveBeenCalledWith({ name: 'login', query: { next: 'tutor-report' } })
  })
})
