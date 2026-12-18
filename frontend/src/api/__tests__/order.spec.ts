import { afterEach, describe, expect, it, vi } from 'vitest'
import { AxiosError, type AxiosAdapter } from 'axios'
import { http } from '../http'
import { resetCsrf } from '../auth'
import { ApiError } from '../errors'
import { amendOrder, cancelOrder, getOrderExecutions, getUnfilledOrders, placeOrder } from '../order'
import type { OrderSide, PlaceOrderRequest } from '@/types/order'

const originalAdapter = http.defaults.adapter
const key = 'a1111111-1111-4111-8111-111111111111'
const accepted = { status: 'ACCEPTED', orderNumber: '0000123' }
const proof = { token: 'csrf', headerName: 'X-CSRF-TOKEN' }
const success = (data: unknown) => ({ success: true, data, error: null })

afterEach(() => {
  resetCsrf()
  http.defaults.adapter = originalAdapter
  vi.restoreAllMocks()
})

describe('기존 주문 HTTP API 연동', () => {
  it.each(['BUY', 'SELL'] as const)('%s 지정가·시장가 본문과 헤더를 전달한다', async (side: OrderSide) => {
    const adapter: AxiosAdapter = vi.fn<AxiosAdapter>(async config => ({
      data: success(config.url === '/auth/csrf' ? proof : accepted),
      status: 200, statusText: 'OK', headers: {}, config,
    }))
    http.defaults.adapter = adapter
    const onSend = vi.fn<() => void>()
    const requests: PlaceOrderRequest[] = [
      { stockCode: '0015G0', orderType: 'LIMIT', quantity: 999999999999, price: 1 },
      { stockCode: '005930', orderType: 'MARKET', quantity: 3 },
    ]
    for (const request of requests) {
      await expect(placeOrder(side, request, key, onSend)).resolves.toEqual(accepted)
    }
    expect(adapter).toHaveBeenCalledTimes(3)
    expect(onSend).toHaveBeenCalledTimes(2)
    const calls = vi.mocked(adapter).mock.calls
    expect(calls[0]![0]).toMatchObject({ url: '/auth/csrf', timeout: 5000 })
    for (const [index, request] of requests.entries()) {
      const config = calls[index + 1]![0]
      expect(config).toMatchObject({ url: '/me/orders/' + side.toLowerCase(), method: 'post', timeout: 10000 })
      expect(config.headers.get('Idempotency-Key')).toBe(key)
      expect(config.headers.get('X-CSRF-TOKEN')).toBe('csrf')
      expect(JSON.parse(config.data)).toEqual(request)
    }
    expect(http.defaults.timeout).toBe(5000)
  })

  it('CSRF 조회 실패에서는 주문 전송 시작을 알리지 않는다', async () => {
    http.defaults.adapter = vi.fn<AxiosAdapter>(async () => { throw new AxiosError('network', 'ERR_NETWORK') })
    const onSend = vi.fn<() => void>()
    await expect(placeOrder('BUY', { stockCode: '005930', orderType: 'MARKET', quantity: 1 }, key, onSend))
      .rejects.toMatchObject({ code: 'NETWORK_ERROR' })
    expect(http.defaults.adapter).toHaveBeenCalledTimes(1)
    expect(onSend).not.toHaveBeenCalled()
  })

  it.each(['ECONNABORTED', 'ERR_NETWORK'])('POST 시작 후 %s 실패는 전송 시작을 유지한다', async errorCode => {
    const adapter = vi.fn<AxiosAdapter>(async config => {
      if (config.url === '/auth/csrf') return { data: success(proof), status: 200, statusText: 'OK', headers: {}, config }
      throw new AxiosError('통신 실패', errorCode)
    })
    http.defaults.adapter = adapter
    const onSend = vi.fn<() => void>()
    await expect(placeOrder('BUY', { stockCode: '005930', orderType: 'MARKET', quantity: 1 }, key, onSend))
      .rejects.toMatchObject({ code: 'NETWORK_ERROR' })
    expect(onSend).toHaveBeenCalledTimes(1)
    expect(adapter).toHaveBeenCalledTimes(2)
  })

  it('예상하지 못한 성공 HTTP 상태도 접수로 반환하지 않는다', async () => {
    vi.spyOn(http, 'get').mockResolvedValue({ data: success(proof) })
    vi.spyOn(http, 'post').mockResolvedValue({ status: 201, data: success(accepted) })
    await expect(placeOrder('BUY', { stockCode: '005930', orderType: 'MARKET', quantity: 1 }, key, vi.fn<() => void>()))
      .rejects.toMatchObject({ code: 'UNKNOWN_ERROR', status: 201 })
  })

  it.each([
    { status: 'ACCEPTED' }, { status: 'ACCEPTED', orderNumber: '' },
    { status: 'ACCEPTED', orderNumber: 123 }, { status: 'ACCEPTED', orderNumber: '123\n' },
    { status: 'ACCEPTED', orderNumber: 'abc' }, { status: 'FILLED', orderNumber: '0000123' },
  ])('비정상 접수 응답은 미확인으로 처리한다 (%j)', async data => {
    vi.spyOn(http, 'get').mockResolvedValue({ data: success(proof) })
    vi.spyOn(http, 'post').mockResolvedValue({ status: 200, data: success(data) })
    await expect(placeOrder('BUY', { stockCode: '005930', orderType: 'MARKET', quantity: 1 }, key, vi.fn<() => void>()))
      .rejects.toMatchObject({ code: 'ORDER_RESULT_UNKNOWN' })
  })
})

describe('정정·취소 API 연동', () => {
  it('정정과 취소의 경로·본문·헤더를 전달하고 대상 주문번호의 앞자리 0을 보존한다', async () => {
    const adapter: AxiosAdapter = vi.fn<AxiosAdapter>(async config => ({
      data: success(config.url === '/auth/csrf' ? proof : { status: 'ACCEPTED', orderNumber: '0000141' }),
      status: 200, statusText: 'OK', headers: {}, config,
    }))
    http.defaults.adapter = adapter
    const onSend = vi.fn<() => void>()

    await expect(amendOrder('0000140', { stockCode: '0001A0', quantity: 0, price: 70500 }, key, onSend))
      .resolves.toEqual({ status: 'ACCEPTED', orderNumber: '0000141' })
    await cancelOrder('0000140', { stockCode: '005930', quantity: 2 }, key, onSend)

    const calls = vi.mocked(adapter).mock.calls.map(([config]) => config).filter(config => config.url !== '/auth/csrf')
    expect(calls.map(config => [config.method, config.url, config.timeout])).toEqual([
      ['post', '/me/orders/0000140/corrections', 10000],
      ['post', '/me/orders/0000140/cancellations', 10000],
    ])
    expect(JSON.parse(calls[0]!.data)).toEqual({ stockCode: '0001A0', quantity: 0, price: 70500 })
    expect(JSON.parse(calls[1]!.data)).toEqual({ stockCode: '005930', quantity: 2 })
    expect(calls.every(config => config.headers.get('Idempotency-Key') === key)).toBe(true)
    expect(calls.every(config => config.headers.get('X-CSRF-TOKEN') === 'csrf')).toBe(true)
    expect(onSend).toHaveBeenCalledTimes(2)
  })

  it.each([
    ['정정', () => amendOrder('0000140', { stockCode: '005930', quantity: 0, price: 1 }, key, vi.fn<() => void>())],
    ['취소', () => cancelOrder('0000140', { stockCode: '005930', quantity: 0 }, key, vi.fn<() => void>())],
  ])('%s 접수 응답이 비정상이면 미확인으로 처리한다', async (_, submit) => {
    vi.spyOn(http, 'get').mockResolvedValue({ data: success(proof) })
    vi.spyOn(http, 'post').mockResolvedValue({ status: 200, data: success({ status: 'ACCEPTED', orderNumber: '' }) })
    await expect(submit()).rejects.toMatchObject({ code: 'ORDER_RESULT_UNKNOWN' })
  })

  it('사유별 거절 422를 ApiError로 전달한다', async () => {
    vi.spyOn(http, 'get').mockResolvedValue({ data: success(proof) })
    vi.spyOn(http, 'post').mockRejectedValue(new ApiError('ORDER_NOTHING_TO_CHANGE', '정정·취소할 수량이 없습니다.', 422))
    await expect(cancelOrder('0000140', { stockCode: '005930', quantity: 0 }, key, vi.fn<() => void>()))
      .rejects.toMatchObject({ code: 'ORDER_NOTHING_TO_CHANGE', status: 422 })
  })
})

describe('주문 내역 조회 API 연동', () => {
  const page = { items: [], hasMore: false, nextCursor: null }

  it('미체결·체결 경로와 필터·커서·signal을 전달하고 기본 필터 값은 생략한다', async () => {
    const adapter = vi.fn<AxiosAdapter>(async config => ({
      data: success(page), status: 200, statusText: 'OK', headers: {}, config,
    }))
    http.defaults.adapter = adapter
    const signal = new AbortController().signal

    await expect(getUnfilledOrders({ stockCode: '', side: 'ALL' }, undefined, signal)).resolves.toEqual(page)
    await getUnfilledOrders({ stockCode: '0001A0', side: 'BUY' }, 'a+b/==', signal)
    await getOrderExecutions({ stockCode: '', side: 'SELL' }, undefined, signal)
    await getOrderExecutions({ stockCode: '005930', side: 'ALL' }, 'next', signal)

    expect(adapter.mock.calls.map(([config]) => http.getUri(config))).toEqual([
      '/api/me/orders/unfilled',
      '/api/me/orders/unfilled?stockCode=0001A0&side=BUY&cursor=a%2Bb%2F%3D%3D',
      '/api/me/orders/executions?side=SELL',
      '/api/me/orders/executions?stockCode=005930&cursor=next',
    ])
    expect(adapter.mock.calls.every(([config]) => config.signal === signal && config.method === 'get')).toBe(true)
  })

  it.each([
    ['미체결', getUnfilledOrders],
    ['체결', getOrderExecutions],
  ] as const)('%s 조회 실패를 ApiError로 전달한다', async (_, query) => {
    http.defaults.adapter = async config => {
      throw new AxiosError('failed', 'ERR_BAD_REQUEST', config, undefined, {
        config, status: 429, statusText: '', headers: {},
        data: { success: false, data: null, error: { code: 'KIWOOM_RATE_LIMIT', message: '호출 한도' } },
      })
    }
    await expect(query({ stockCode: '', side: 'ALL' })).rejects.toMatchObject({
      name: 'ApiError', status: 429, code: 'KIWOOM_RATE_LIMIT', message: '호출 한도',
    })
  })
})
