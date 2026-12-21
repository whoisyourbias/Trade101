import { getAdapter, type AxiosAdapter, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import { http } from './http'
import type { TutorHome } from '@/types/tutor'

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

type MockHandler = (config: InternalAxiosRequestConfig) => Promise<{ status: number; data: unknown }>

const handlers: Record<MockName, { matches: (config: InternalAxiosRequestConfig) => boolean; handle: MockHandler }> = {
  home: {
    matches: (config) => config.method === 'get' && config.url === '/me/tutor/home',
    handle: async () => ({ status: 200, data: { success: true, data: home, error: null } }),
  },
  report: {
    matches: () => false,
    handle: async () => ({ status: 404, data: null }),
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
      const { AxiosError } = await import('axios')
      throw new AxiosError(`mock ${status}`, 'ERR_BAD_RESPONSE', config, undefined, response)
    }
    return response
  }
  http.defaults.adapter = adapter
  console.info(`[tutor mocks] ${names.join(', ')}`)
}
