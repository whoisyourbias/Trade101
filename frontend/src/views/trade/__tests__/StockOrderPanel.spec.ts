import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { http } from '@/api/http'
import { ApiError } from '@/api/errors'
import { resetCsrf } from '@/api/auth'
import { unknownOrderMessage } from '@/api/order'
import StockOrderPanel from '../StockOrderPanel.vue'

const stream = vi.hoisted(() => ({ emit: undefined as undefined | ((message: { event: string; data: string }) => void) }))
vi.mock('@/api/memberSse', () => ({
  readMemberStream: (_: AbortSignal, onMessage: (message: { event: string; data: string }) => void) => {
    stream.emit = onMessage
    return new Promise<void>(() => {})
  },
}))

const proof = (token = 'csrf') => ({ data: { success: true, data: { token, headerName: 'X-CSRF-TOKEN' } } })
const accepted = { status: 200, data: { success: true, data: { status: 'ACCEPTED', orderNumber: '0000123' } } }
const firstKey = 'a1111111-1111-4111-8111-111111111111'
const secondKey = 'b2222222-2222-4222-8222-222222222222'

function panel(side: 'BUY' | 'SELL' = 'BUY', stockCode = '005930') {
  return mount(StockOrderPanel, {
    props: { side, stockCode, stockName: '테스트 종목' },
    global: { plugins: [createPinia()], stubs: { RouterLink: RouterLinkStub } },
  })
}

function orderUpdate(orderNumber: string, overrides: Record<string, unknown> = {}) {
  stream.emit!({
    event: 'order-update',
    data: JSON.stringify({
      orderNumber, stockCode: '005930', status: 'EXECUTED', cumulativeFilledQuantity: 1,
      remainingQuantity: 2, observedAt: '2026-12-18T01:00:00Z', ...overrides,
    }),
  })
}

type Panel = ReturnType<typeof panel>
function button(wrapper: Panel, text: string) {
  const found = wrapper.findAll('button').find(item => item.text() === text)
  if (!found) throw new Error('버튼을 찾을 수 없습니다: ' + text)
  return found
}

async function enter(wrapper: Panel, quantity: string, price?: string) {
  await wrapper.findAll('input')[0]!.setValue(quantity)
  if (price !== undefined) await wrapper.findAll('input')[1]!.setValue(price)
  await wrapper.get('form').trigger('submit')
}

async function submit(wrapper: Panel) {
  await button(wrapper, '최종 제출').trigger('click')
  await flushPromises()
}

beforeEach(() => {
  vi.spyOn(http, 'get').mockResolvedValue(proof())
  vi.spyOn(http, 'post').mockResolvedValue(accepted)
  vi.spyOn(crypto, 'randomUUID').mockReturnValueOnce(firstKey).mockReturnValue(secondKey)
})

afterEach(() => {
  resetCsrf()
  vi.restoreAllMocks()
})

describe('주문 조건 입력·확인', () => {
  it.each(['1', '999999999999'])('지정가와 시장가 경곗값 %s을 허용한다', async amount => {
    const wrapper = panel()
    await enter(wrapper, amount, amount)
    expect(wrapper.text()).toContain(Number(amount).toLocaleString('ko-KR') + '원')
    await button(wrapper, '수정').trigger('click')
    await button(wrapper, '시장가').trigger('click')
    expect(wrapper.findAll('input')).toHaveLength(1)
    expect(wrapper.get('input').element.value).toBe(amount)
    await enter(wrapper, amount)
    expect(wrapper.text()).toContain('시장가')
    expect(wrapper.find('dt').exists()).toBe(true)
    expect(wrapper.findAll('dt').map(item => item.text())).not.toContain('가격')
    expect(http.post).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it.each(['', '0', '-1', '1.5', '1000000000000', '문자', '1e2', ' 1'])('잘못된 수량·가격 %j을 거절한다', async value => {
    const wrapper = panel()
    await enter(wrapper, value, value)
    expect(wrapper.findAll('[role="alert"]')).toHaveLength(2)
    expect(wrapper.find('form').exists()).toBe(true)
    await button(wrapper, '시장가').trigger('click')
    await enter(wrapper, value)
    expect(wrapper.findAll('[role="alert"]')).toHaveLength(1)
    expect(http.post).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('매도 종목코드 원문과 수정한 조건을 확인한 뒤에만 제출한다', async () => {
    const wrapper = panel('SELL', '0015G0')
    expect(wrapper.text()).toContain('매도 주문')
    expect(wrapper.text()).toContain('0015G0')
    await enter(wrapper, '3', '50000')
    expect(wrapper.text()).toContain('3주')
    expect(wrapper.text()).toContain('50,000원')
    await button(wrapper, '수정').trigger('click')
    expect(wrapper.findAll('input')[0]!.element.value).toBe('3')
    await enter(wrapper, '5', '51000')
    expect(wrapper.text()).toContain('5주')
    expect(wrapper.text()).toContain('51,000원')
    expect(http.post).not.toHaveBeenCalled()
    await submit(wrapper)
    expect(http.post).toHaveBeenCalledExactlyOnceWith('/me/orders/sell',
      { stockCode: '0015G0', orderType: 'LIMIT', quantity: 5, price: 51000 },
      { timeout: 10000, headers: { 'Idempotency-Key': firstKey, 'X-CSRF-TOKEN': 'csrf' } })
    expect(wrapper.text()).toContain('주문 접수')
    expect(wrapper.text()).toContain('0000123')
    expect(wrapper.text()).not.toContain('체결')
    wrapper.unmount()
  })

  it('시장가 전환 후 가격을 비우고 시장가 요청에서 생략한다', async () => {
    const wrapper = panel()
    await wrapper.findAll('input')[1]!.setValue('50000')
    await button(wrapper, '시장가').trigger('click')
    await button(wrapper, '지정가').trigger('click')
    expect(wrapper.findAll('input')[1]!.element.value).toBe('')
    await button(wrapper, '시장가').trigger('click')
    await enter(wrapper, '3')
    await submit(wrapper)
    expect(vi.mocked(http.post).mock.calls[0]![1]).toEqual({ stockCode: '005930', orderType: 'MARKET', quantity: 3 })
    wrapper.unmount()
  })
})

describe('접수 뒤 실시간 상태', () => {
  it('같은 주문번호 이벤트만 상태·누적 체결 수량·잔량에 반영하고 값이 없는 수량은 이전 값을 유지한다', async () => {
    const wrapper = panel()
    await enter(wrapper, '3', '50000')
    await submit(wrapper)
    expect(wrapper.find('[data-testid="live-order-status"]').exists()).toBe(false)

    orderUpdate('123', { status: 'CANCELLED', cumulativeFilledQuantity: 0, remainingQuantity: 0 })
    orderUpdate('0000124')
    await flushPromises()
    expect(wrapper.find('[data-testid="live-order-status"]').exists()).toBe(false)

    orderUpdate('0000123', { cumulativeFilledQuantity: 1, remainingQuantity: 2 })
    await flushPromises()
    const live = wrapper.get('[data-testid="live-order-status"]')
    expect(live.findAll('dd').map(item => item.text())).toEqual(['체결', '1주', '2주'])

    orderUpdate('0000123', { cumulativeFilledQuantity: null, remainingQuantity: 0 })
    await flushPromises()
    expect(live.findAll('dd').map(item => item.text())).toEqual(['체결', '1주', '0주'])
    wrapper.unmount()
  })
})

describe('주문 제출·결과', () => {
  it('응답 대기 중에는 중복 제출·수정·닫기를 차단한다', async () => {
    const wrapper = panel()
    let resolve!: (value: typeof accepted) => void
    vi.mocked(http.post).mockReturnValue(new Promise(done => { resolve = done }))
    await enter(wrapper, '1', '50000')
    const final = button(wrapper, '최종 제출')
    // Vue의 DOM 갱신 이전에도 연속 이벤트를 막는다.
    final.element.click()
    final.element.click()
    button(wrapper, '수정').element.click()
    button(wrapper, '닫기').element.click()
    await flushPromises()
    expect(http.post).toHaveBeenCalledTimes(1)
    expect(crypto.randomUUID).toHaveBeenCalledTimes(1)
    expect(wrapper.findAll('button').every(item => item.element.disabled)).toBe(true)
    expect(wrapper.emitted('close')).toBeUndefined()
    resolve(accepted)
    await flushPromises()
    expect(wrapper.text()).toContain('0000123')
    wrapper.unmount()
  })

  it('거절 후 조건 확인을 거쳐 새 UUID로 제출한다', async () => {
    const wrapper = panel()
    vi.mocked(http.post).mockRejectedValueOnce(new ApiError('ORDER_REJECTED', '거절 안내', 422))
    await enter(wrapper, '1', '50000')
    await submit(wrapper)
    expect(wrapper.text()).toContain('주문 거절')
    expect(wrapper.text()).not.toContain('주문 접수')
    await button(wrapper, '다시 주문').trigger('click')
    await wrapper.get('form').trigger('submit')
    expect(http.post).toHaveBeenCalledTimes(1)
    await submit(wrapper)
    expect(vi.mocked(http.post).mock.calls.map(call => call[2]?.headers?.['Idempotency-Key'])).toEqual([firstKey, secondKey])
    wrapper.unmount()
  })

  it.each([
    ['ORDER_PROCESSING', 409, '주문 처리 중'],
    ['ORDER_RESULT_UNKNOWN', 502, unknownOrderMessage],
    ['NETWORK_ERROR', undefined, unknownOrderMessage],
    ['UNKNOWN_ERROR', 500, unknownOrderMessage],
    ['INTERNAL_ERROR', 500, unknownOrderMessage],
    ['IDEMPOTENCY_KEY_CONFLICT', 409, '같은 요청 키에 다른 주문 내용이 사용되었습니다.'],
  ] as const)('%s 결과에서는 추가 제출을 제공하지 않는다', async (code, status, message) => {
    const wrapper = panel()
    vi.mocked(http.post).mockRejectedValueOnce(new ApiError(code, '서버 응답', status))
    await enter(wrapper, '1', '50000')
    await submit(wrapper)
    expect(wrapper.text()).toContain(message)
    expect(wrapper.findAll('button').map(item => item.text())).toEqual(['닫기'])
    expect(http.post).toHaveBeenCalledTimes(1)
    expect(crypto.randomUUID).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).not.toContain('주문 접수')
    wrapper.unmount()
  })

  it.each(['CSRF_INVALID', 'KIWOOM_RATE_LIMIT', 'KIWOOM_UPSTREAM_ERROR', 'csrf-lookup'] as const)('%s 미전송은 같은 키로 명시적으로 재제출한다', async code => {
    const wrapper = panel()
    if (code === 'csrf-lookup') {
      vi.mocked(http.get).mockRejectedValueOnce(new ApiError('NETWORK_ERROR', '통신 오류'))
    } else {
      const status = code === 'CSRF_INVALID' ? 403 : code === 'KIWOOM_RATE_LIMIT' ? 429 : 502
      vi.mocked(http.post).mockRejectedValueOnce(new ApiError(code, '다시 제출해 주세요', status))
      vi.mocked(http.get).mockResolvedValueOnce(proof()).mockResolvedValueOnce(proof('renewed'))
    }
    await enter(wrapper, '3', '50000')
    await submit(wrapper)
    const initialPosts = code === 'csrf-lookup' ? 0 : 1
    expect(http.post).toHaveBeenCalledTimes(initialPosts)
    expect(http.get).toHaveBeenCalledTimes(code === 'CSRF_INVALID' ? 2 : 1)
    await button(wrapper, '다시 제출').trigger('click')
    expect(http.post).toHaveBeenCalledTimes(initialPosts)
    await submit(wrapper)
    expect(http.post).toHaveBeenCalledTimes(initialPosts + 1)
    const calls = vi.mocked(http.post).mock.calls
    expect(calls.every(call => call[2]?.headers?.['Idempotency-Key'] === firstKey)).toBe(true)
    expect(calls.every(call => JSON.stringify(call[1]) === JSON.stringify({ stockCode: '005930', quantity: 3, orderType: 'LIMIT', price: 50000 }))).toBe(true)
    expect(calls[calls.length - 1]?.[2]?.headers?.['X-CSRF-TOKEN']).toBe(code === 'CSRF_INVALID' ? 'renewed' : 'csrf')
    expect(crypto.randomUUID).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it.each([['3', firstKey], ['5', secondKey]])('미전송 후 수정한 수량 %s에 맞는 UUID를 사용한다', async (quantity, expectedKey) => {
    const wrapper = panel()
    vi.mocked(http.post).mockRejectedValueOnce(new ApiError('KIWOOM_RATE_LIMIT', '다시 제출해 주세요', 429))
    await enter(wrapper, '3', '50000')
    await submit(wrapper)
    await button(wrapper, '다시 제출').trigger('click')
    await button(wrapper, '수정').trigger('click')
    await enter(wrapper, quantity, '50000')
    await submit(wrapper)
    expect(vi.mocked(http.post).mock.calls[1]?.[2]?.headers?.['Idempotency-Key']).toBe(expectedKey)
    wrapper.unmount()
  })

  it('입력 오류 후 수정한 조건은 새 UUID를 사용한다', async () => {
    const wrapper = panel()
    vi.mocked(http.post).mockRejectedValueOnce(new ApiError('INVALID_INPUT', '입력 오류', 400))
    await enter(wrapper, '1', '50000')
    await submit(wrapper)
    await button(wrapper, '조건 수정').trigger('click')
    await enter(wrapper, '2', '50000')
    await submit(wrapper)
    expect(vi.mocked(http.post).mock.calls[1]?.[2]?.headers?.['Idempotency-Key']).toBe(secondKey)
    wrapper.unmount()
  })

  it.each([['AUTH_REQUIRED', 401, '로그인'], ['KIWOOM_CONNECTION_REQUIRED', 403, '모의투자 연결 설정']] as const)
    ('%s 인증·연결 안내를 표시한다', async (code, status, link) => {
      const wrapper = panel()
      vi.mocked(http.post).mockRejectedValueOnce(new ApiError(code, '연결 필요', status))
      await enter(wrapper, '1', '50000')
      await submit(wrapper)
      expect(wrapper.text()).toContain(link)
      expect(wrapper.findAll('button').map(item => item.text())).toEqual(['닫기'])
      wrapper.unmount()
    })

  it('장 운영 시간 외 거절은 장 마감으로 안내하고 닫기만 제공한다', async () => {
    const wrapper = panel()
    const message = '장 운영 시간이 아니어서 주문할 수 없습니다. 장 운영 시간에 다시 주문해 주세요.'
    vi.mocked(http.post).mockRejectedValueOnce(new ApiError('ORDER_MARKET_CLOSED', message, 422))
    await enter(wrapper, '1', '50000')
    await submit(wrapper)
    expect(wrapper.get('[role=alert] strong').text()).toBe('장 마감')
    expect(wrapper.text()).toContain(message)
    expect(wrapper.text()).not.toContain('결과 미확인')
    expect(wrapper.text()).not.toContain('주문 거절')
    expect(wrapper.findAll('button').map(item => item.text())).toEqual(['닫기'])
    expect(wrapper.find('[data-testid=order-history-link]').exists()).toBe(false)
    expect(http.post).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('주문번호가 누락된 응답은 접수로 표시하지 않는다', async () => {
    const wrapper = panel()
    vi.mocked(http.post).mockResolvedValueOnce({ status: 200, data: { success: true, data: { status: 'ACCEPTED' } } })
    await enter(wrapper, '1', '50000')
    await submit(wrapper)
    expect(wrapper.text()).toContain(unknownOrderMessage)
    expect(wrapper.text()).not.toContain('주문 접수')
    wrapper.unmount()
  })
})

describe('주문 내역 이동', () => {
  it.each([
    ['ACCEPTED', undefined, '주문 접수'],
    ['ORDER_PROCESSING', 409, '주문 처리 중'],
    ['ORDER_RESULT_UNKNOWN', 502, unknownOrderMessage],
  ] as const)('%s 결과에서 모의투자 주문 내역 화면 링크를 표시한다', async (code, status, message) => {
    const wrapper = panel()
    if (status !== undefined) vi.mocked(http.post).mockRejectedValueOnce(new ApiError(code, '서버 응답', status))
    expect(wrapper.find('[data-testid=order-history-link]').exists()).toBe(false)
    await enter(wrapper, '1', '50000')
    await submit(wrapper)
    expect(wrapper.text()).toContain(message)
    const link = wrapper.get('[data-testid=order-history-link]')
    expect(link.text()).toBe('주문 내역 보기')
    expect(link.findComponent(RouterLinkStub).props('to')).toEqual({ name: 'trade' })
    wrapper.unmount()
  })

  it.each([
    ['ORDER_REJECTED', 422],
    ['ORDER_MARKET_CLOSED', 422],
    ['INVALID_INPUT', 400],
    ['IDEMPOTENCY_KEY_CONFLICT', 409],
  ] as const)('%s 결과에서는 주문 내역 링크를 표시하지 않는다', async (code, status) => {
    const wrapper = panel()
    vi.mocked(http.post).mockRejectedValueOnce(new ApiError(code, '서버 응답', status))
    await enter(wrapper, '1', '50000')
    await submit(wrapper)
    expect(wrapper.find('[data-testid=order-history-link]').exists()).toBe(false)
    wrapper.unmount()
  })
})
