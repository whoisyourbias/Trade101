import { AxiosError, getAdapter, type AxiosAdapter, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import { http } from './http'
import type { LearningReport, TutorHome } from '@/types/tutor'

/**
 * 개발 서버 전용 튜터 모의 응답. `VITE_TUTOR_MOCKS=home,report`처럼 켠 API만 가로채고
 * 나머지 요청은 실제 서버로 보낸다. main.ts가 개발 모드에서만 불러오므로 빌드 결과에 들어가지 않는다.
 */
type MockName = 'home' | 'report'

const home: TutorHome = {
  areas: [
    { area: 'BASIC', tutorials: [{
      id: 'tutorial-01', order: 1, title: '첫 주식 매수', description: '가상 종목을 시장가와 지정가로 매수하며 두 주문의 차이를 익혀요.',
      concepts: [{ id: 'market-order', name: '시장가 주문' }, { id: 'limit-order', name: '지정가 주문' }], estimatedMinutes: 10, status: 'COMPLETED',
    }] },
    { area: 'ORDER', tutorials: [] },
    { area: 'SETTLEMENT', tutorials: [{
      id: 'tutorial-03', order: 3, title: '지정가 미체결과 예약 현금', description: '미체결 지정가 매수의 예약 현금과 이후 체결 때 돌아오는 차액을 확인해요.',
      concepts: [{ id: 'pending-order', name: '미체결 주문' }, { id: 'reserved-cash', name: '예약 현금' }], estimatedMinutes: 10, status: 'INCOMPLETE',
    }] },
    { area: 'PORTFOLIO', tutorials: [{
      id: 'tutorial-02', order: 2, title: '매도로 수익 실현과 손절', description: '같은 가격에 산 주식을 상승 구간과 하락 구간에서 팔며 실현 손익을 비교해요.',
      concepts: [{ id: 'take-profit', name: '수익 실현' }, { id: 'stop-loss', name: '손절' }], estimatedMinutes: 10, status: 'INCOMPLETE',
    }] },
    { area: 'CHART', tutorials: [] },
  ],
}

const report: LearningReport = {
  generatedAt: new Date().toISOString(),
  conceptNames: { 'order-type': '지정가와 시장가', 'deposit-and-orderable-cash': '예수금과 주문 가능액', candle: '캔들' },
  sections: [
    { key: 'SUMMARY', title: '종합 평가', body: '[모의 응답] 지정가와 시장가의 차이를 스스로 고를 수 있어요. 주문 가능액은 단서를 보고 고쳐 맞혔어요.' },
    { key: 'ADVICE', title: '학습 조언', body: '[모의 응답] 3-1에서 예약 현금이 주문 가능액에서 빠진 이유를 다시 확인해 보세요.' },
  ],
  evaluation: {
    overallProgressPercent: 75,
    overallFirstTryAccuracy: { numerator: 3, denominator: 4, percent: 75 },
    overallRetrySuccessRate: { numerator: 1, denominator: 1, percent: 100 },
    areas: [
      { area: 'BASIC', progressPercent: null, conceptIds: [] },
      { area: 'ORDER', progressPercent: 100, conceptIds: ['order-type'] },
      { area: 'SETTLEMENT', progressPercent: 50, conceptIds: ['deposit-and-orderable-cash'] },
      { area: 'PORTFOLIO', progressPercent: null, conceptIds: [] },
      { area: 'CHART', progressPercent: null, conceptIds: ['candle'] },
    ],
    concepts: [
      { conceptId: 'order-type', area: 'ORDER', progress: { numerator: 4, denominator: 4, percent: 100 },
        finalAccuracy: { numerator: 4, denominator: 4, percent: 100 }, status: 'MASTERED', reasons: ['ALL_CONDITIONS_MET'],
        judgedIndependentItemCount: 4, correctQuizCount: 1, firstTryAccuracy: { numerator: 3, denominator: 3, percent: 100 }, retrySuccessRate: null },
      { conceptId: 'deposit-and-orderable-cash', area: 'SETTLEMENT', progress: { numerator: 2, denominator: 4, percent: 50 },
        finalAccuracy: { numerator: 1, denominator: 1, percent: 100 }, status: 'IN_PROGRESS', reasons: ['PROGRESS_INCOMPLETE', 'INSUFFICIENT_INDEPENDENT_ITEMS', 'NO_CORRECT_QUIZ'],
        judgedIndependentItemCount: 1, correctQuizCount: 0, firstTryAccuracy: { numerator: 0, denominator: 1, percent: 0 }, retrySuccessRate: { numerator: 1, denominator: 1, percent: 100 } },
      { conceptId: 'candle', area: 'CHART', progress: null, finalAccuracy: null, status: 'NOT_STARTED', reasons: ['NO_EVALUATION_ITEMS'],
        judgedIndependentItemCount: 0, correctQuizCount: 0, firstTryAccuracy: null, retrySuccessRate: null },
    ],
  },
}

const delay = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

/** 주소의 `?mockReport=not-eligible|fail`로 오류 응답을 고른다. */
function reportScenario(): string {
  return new URLSearchParams(window.location.search).get('mockReport') ?? 'success'
}

type MockHandler = (config: InternalAxiosRequestConfig) => Promise<{ status: number; data: unknown }>

const handlers: Record<MockName, { matches: (config: InternalAxiosRequestConfig) => boolean; handle: MockHandler }> = {
  home: {
    matches: (config) => config.method === 'get' && config.url === '/me/tutor/home',
    handle: async () => ({ status: 200, data: { success: true, data: home, error: null } }),
  },
  report: {
    matches: (config) => config.url === '/me/tutor/reports' || config.url === '/me/tutor/reports/latest',
    handle: async (config) => {
      if (config.url === '/me/tutor/reports/latest') {
        return { status: 404, data: { success: false, data: null, error: { code: 'NOT_FOUND', message: '리포트가 없습니다.' } } }
      }
      await delay(1500)
      const scenario = reportScenario()
      if (scenario === 'not-eligible') {
        return { status: 400, data: { success: false, data: null, error: { code: 'TUTOR_REPORT_NOT_ELIGIBLE', message: '완료 이력이 없습니다.' } } }
      }
      if (scenario === 'fail') {
        return { status: 500, data: { success: false, data: null, error: { code: 'INTERNAL_ERROR', message: '리포트 생성에 실패했습니다.' } } }
      }
      return { status: 200, data: { success: true, data: { ...report, generatedAt: new Date().toISOString() }, error: null } }
    },
  },
}

export function enabledMocks(setting: string | undefined): MockName[] {
  return (setting ?? '').split(',').map((name) => name.trim()).filter((name): name is MockName => name in handlers)
}

/** 켠 모의 응답만 가로채는 어댑터를 http 인스턴스에 설치한다. */
export function installTutorMocks(setting: string | undefined) {
  const names = enabledMocks(setting)
  if (names.length === 0) return
  const real = getAdapter(http.defaults.adapter)
  const adapter: AxiosAdapter = async (config) => {
    const name = names.find((candidate) => handlers[candidate].matches(config))
    if (name === undefined) return real(config)
    const { status, data } = await handlers[name].handle(config)
    const response: AxiosResponse = { data, status, statusText: String(status), headers: {}, config }
    if (status >= 400) {
      throw new AxiosError(`mock ${status}`, 'ERR_BAD_RESPONSE', config, undefined, response)
    }
    return response
  }
  http.defaults.adapter = adapter
  console.info(`[tutor mocks] ${names.join(', ')}`)
}
