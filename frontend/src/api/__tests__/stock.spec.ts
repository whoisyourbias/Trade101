import { afterEach, describe, expect, it, vi } from 'vitest'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { http } from '../http'
import { searchStocks } from '../stock'

const originalAdapter = http.defaults.adapter
const ok = (config: InternalAxiosRequestConfig, data: unknown) => ({
  data: { success: true, data, error: null }, status: 200, statusText: 'OK', headers: {}, config,
})

afterEach(() => {
  http.defaults.adapter = originalAdapter
})

describe('종목 검색 API 연동', () => {
  it('검색어를 q로 보내고 결과 목록을 돌려준다', async () => {
    const items = [{ stockCode: '005930', stockName: '삼성전자', market: 'KOSPI' }]
    const adapter = vi.fn<AxiosAdapter>(async config => ok(config, { items }))
    http.defaults.adapter = adapter
    await expect(searchStocks('삼성전')).resolves.toEqual({ items })
    expect(adapter.mock.calls[0]![0]).toMatchObject({ url: '/stocks/search', method: 'get', params: { q: '삼성전' } })
  })

  it('목록 준비 중 응답은 서버 코드와 메시지를 담아 실패한다', async () => {
    http.defaults.adapter = vi.fn<AxiosAdapter>(async config => {
      throw new AxiosError('unavailable', 'ERR_BAD_RESPONSE', config, null, {
        data: { success: false, data: null, error: { code: 'STOCK_SEARCH_NOT_READY', message: '종목 목록을 준비하고 있습니다.' } },
        status: 503, statusText: 'Service Unavailable', headers: {}, config,
      })
    })
    await expect(searchStocks('삼성')).rejects.toMatchObject({
      code: 'STOCK_SEARCH_NOT_READY', message: '종목 목록을 준비하고 있습니다.', status: 503,
    })
  })
})
