import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as authApi from '@/api/auth'
import { ApiError } from '@/api/errors'
import * as orderApi from '@/api/order'
import { useAuthStore } from '@/stores/auth'
import type { OrderExecutionItem, UnfilledOrderItem } from '@/types/order'
import TradeView from '../TradeView.vue'
import { connected, executionItem, orderPage, unfilledItem } from './fixtures'

const replace = vi.fn<(location: unknown) => Promise<void>>(() => Promise.resolve())

vi.mock('@/api/order', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/order')>(),
  getUnfilledOrders: vi.fn<typeof orderApi.getUnfilledOrders>(),
  getOrderExecutions: vi.fn<typeof orderApi.getOrderExecutions>(),
  amendOrder: vi.fn<typeof orderApi.amendOrder>(),
  cancelOrder: vi.fn<typeof orderApi.cancelOrder>(),
}))
vi.mock('@/api/auth')
const stream = vi.hoisted(() => ({ emit: undefined as undefined | ((message: { event: string; data: string }) => void) }))
vi.mock('@/api/memberSse', () => ({
  readMemberStream: (_: AbortSignal, onMessage: (message: { event: string; data: string }) => void) => {
    stream.emit = onMessage
    return new Promise<void>(() => {})
  },
}))

function orderUpdate(orderNumber: string, overrides: Record<string, unknown> = {}) {
  stream.emit!({
    event: 'order-update',
    data: JSON.stringify({
      orderNumber, stockCode: '005930', status: 'EXECUTED', cumulativeFilledQuantity: 1,
      remainingQuantity: 1, observedAt: '2026-12-18T01:00:00Z', ...overrides,
    }),
  })
}
vi.mock('vue-router', () => ({ useRouter: () => ({ replace }) }))

const unfilled = vi.mocked(orderApi.getUnfilledOrders)
const executions = vi.mocked(orderApi.getOrderExecutions)
let view: VueWrapper | undefined

function mountView() {
  const pinia = createPinia()
  useAuthStore(pinia).session = connected
  view = mount(TradeView, { global: { plugins: [pinia], stubs: { RouterLink: { template: '<a><slot /></a>' } } } })
  return view
}

function headers(wrapper: VueWrapper) {
  return wrapper.findAll('thead th').map(cell => cell.text())
}

function cells(wrapper: VueWrapper, row = 0) {
  return wrapper.findAll('tbody tr')[row]!.findAll('td').map(cell => cell.text())
}

beforeEach(() => {
  unfilled.mockReset()
  executions.mockReset()
  vi.mocked(orderApi.amendOrder).mockReset()
  vi.mocked(orderApi.cancelOrder).mockReset()
  replace.mockClear()
})

afterEach(() => {
  view?.unmount()
  view = undefined
})

describe('탭과 목록', () => {
  it('기본 탭은 미체결이고 열 구성과 값을 표시한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.get('[role="tab"][aria-selected="true"]').text()).toBe('미체결')
    expect(headers(wrapper)).toEqual(['종목', '방향', '상태', '주문가격', '주문수량', '체결', '잔량', '동작'])
    expect(cells(wrapper).slice(0, 7)).toEqual(['삼성전자 005930', '매수', '접수', '70,000원', '3주', '—', '2주'])
  })

  it('체결 탭은 종목·방향·체결가격·체결수량을 표시한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    executions.mockResolvedValue(orderPage([executionItem]))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.get('[data-testid="tab-executions"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[role="tab"][aria-selected="true"]').text()).toBe('체결')
    expect(headers(wrapper)).toEqual(['종목', '방향', '체결가격', '체결수량'])
    expect(cells(wrapper)).toEqual(['SK하이닉스 000660', '매도', '182,000원', '2주'])
  })

  it('받지 못한 값은 0이 아니라 —로 표시한다', async () => {
    const missing: UnfilledOrderItem = {
      ...unfilledItem, stockName: null, side: null, orderStatusLabel: null,
      orderPrice: null, orderQuantity: null, remainingQuantity: 0,
    }
    const missingExecution: OrderExecutionItem = { ...executionItem, side: 'UNKNOWN', filledPrice: null, filledQuantity: null }
    unfilled.mockResolvedValue(orderPage([missing]))
    executions.mockResolvedValue(orderPage([missingExecution]))
    const wrapper = mountView()
    await flushPromises()
    expect(cells(wrapper).slice(0, 7)).toEqual(['— 005930', '—', '—', '—', '—', '—', '0주'])

    await wrapper.get('[data-testid="tab-executions"]').trigger('click')
    await flushPromises()
    expect(cells(wrapper)).toEqual(['SK하이닉스 000660', '알 수 없음', '—', '—'])
  })

  it.each([
    ['unfilled', '조건에 맞는 미체결 주문이 없습니다.'],
    ['executions', '조건에 맞는 체결 내역이 없습니다.'],
  ])('%s 탭의 빈 결과 문구를 표시한다', async (tab, message) => {
    unfilled.mockResolvedValue(orderPage([]))
    executions.mockResolvedValue(orderPage([]))
    const wrapper = mountView()
    await flushPromises()
    await wrapper.get(`[data-testid="tab-${tab}"]`).trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain(message)
    expect(wrapper.find('table').exists()).toBe(false)
  })

  it('조회 실패는 빈 결과 대신 서버 메시지와 다시 조회를 보여 준다', async () => {
    unfilled.mockRejectedValueOnce(new ApiError('KIWOOM_RATE_LIMIT', '호출 한도에 도달했습니다.', 429))
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem]))
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toBe('호출 한도에 도달했습니다.')
    expect(wrapper.text()).not.toContain('조건에 맞는 미체결 주문이 없습니다.')

    await wrapper.get('[data-testid="retry-history"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.findAll('tbody tr')).toHaveLength(1)
  })

  it('더 보기는 다음 페이지가 있을 때만 보이고 결과를 뒤에 붙인다', async () => {
    unfilled.mockResolvedValueOnce(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    unfilled.mockResolvedValueOnce(orderPage([{ ...unfilledItem, orderNumber: '0000141' }]))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.get('[data-testid="load-more"]').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('tbody tr')).toHaveLength(2)
    expect(wrapper.find('[data-testid="load-more"]').exists()).toBe(false)
  })

  it('필터 형식이 틀리면 요청하지 않고 입력 아래에 안내한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.get('[data-testid="filter-stock-code"]').setValue('abc')
    await wrapper.get('form').trigger('submit')

    expect(unfilled).toHaveBeenCalledTimes(1)
    expect(wrapper.get('#history-stock-code-error').text()).toContain('6자리')
    expect(wrapper.get('[data-testid="filter-stock-code"]').attributes('aria-invalid')).toBe('true')
  })

  it('필터를 적용하면 보이는 탭을 첫 페이지부터 조회한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.get('[data-testid="filter-stock-code"]').setValue('0001a0')
    await wrapper.get('[data-testid="filter-side"]').setValue('SELL')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(unfilled).toHaveBeenLastCalledWith({ stockCode: '0001A0', side: 'SELL' }, undefined, expect.any(AbortSignal))
  })
})

describe('정정·취소', () => {
  function actions(wrapper: VueWrapper, row = 0) {
    return wrapper.findAll('tbody tr')[row]!.findAll('td:last-child button').map(item => item.text())
  }

  it.each([
    ['보통·잔량 있음', { orderTypeLabel: '보통', remainingQuantity: 1 }, ['가격 정정', '취소']],
    ['시장가', { orderTypeLabel: '시장가', remainingQuantity: 1 }, ['취소']],
    ['매매구분 없음', { orderTypeLabel: null, remainingQuantity: 1 }, ['취소']],
    ['잔량 0', { orderTypeLabel: '보통', remainingQuantity: 0 }, []],
    ['잔량 없음', { orderTypeLabel: '보통', remainingQuantity: null }, []],
    ['주문번호 없음', { orderNumber: null, remainingQuantity: 1 }, []],
  ] as const)('%s 행의 동작 버튼', async (_, overrides, expected) => {
    unfilled.mockResolvedValue(orderPage([{ ...unfilledItem, ...overrides }]))
    const wrapper = mountView()
    await flushPromises()
    expect(actions(wrapper)).toEqual(expected)
  })

  it.each([
    ['접수', () => Promise.resolve({ status: 'ACCEPTED' as const, orderNumber: '0000141' })],
    ['거절', async (_: string, __: unknown, ___: string, onSend: () => void) => {
      onSend()
      throw new ApiError('ORDER_NOTHING_TO_CHANGE', '정정·취소할 수량이 없습니다. 주문 내역을 확인해 주세요.', 422)
    }],
  ])('취소 %s 뒤 미체결 탭을 현재 필터로 첫 페이지부터 다시 조회한다', async (_, result) => {
    unfilled.mockResolvedValue(orderPage([unfilledItem], { hasMore: true, nextCursor: 'c1' }))
    vi.mocked(orderApi.cancelOrder).mockImplementation(result)
    const wrapper = mountView()
    await flushPromises()
    await wrapper.get('[data-testid="filter-side"]').setValue('BUY')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    unfilled.mockClear()

    const cancelButton = wrapper.findAll('tbody tr')[0]!.findAll('button').find(item => item.text() === '취소')!
    await cancelButton.trigger('click')
    const dialog = wrapper.get('[role="dialog"]')
    await dialog.get('form').trigger('submit')
    await dialog.get('[data-testid="submit-change"]').trigger('click')
    await flushPromises()

    expect(unfilled).toHaveBeenCalledTimes(1)
    expect(unfilled).toHaveBeenCalledWith({ stockCode: '', side: 'BUY' }, undefined, expect.any(AbortSignal))
    expect(wrapper.find('[role="dialog"]').exists()).toBe(true)
  })

  it('정정 대화상자에 대상 행의 주문번호·종목·잔량을 넘긴다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const wrapper = mountView()
    await flushPromises()

    await wrapper.findAll('tbody tr')[0]!.findAll('button').find(item => item.text() === '가격 정정')!.trigger('click')
    const dialog = wrapper.get('[role="dialog"]')
    expect(dialog.text()).toContain('가격 정정')
    expect(dialog.text()).toContain('주문번호 0000140')
    expect(dialog.text()).toContain('현재 잔량 2주')

    await dialog.findAll('button').find(item => item.text() === '닫기')!.trigger('click')
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false)
  })
})

describe('실시간', () => {
  it('같은 주문번호 행의 상태·체결·잔량만 이벤트 값으로 바꾼다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem, { ...unfilledItem, orderNumber: '140' }]))
    const wrapper = mountView()
    await flushPromises()

    orderUpdate('0000140', { cumulativeFilledQuantity: 1, remainingQuantity: 1 })
    await flushPromises()

    expect(cells(wrapper, 0).slice(2, 7)).toEqual(['체결', '70,000원', '3주', '1주', '1주'])
    expect(cells(wrapper, 1).slice(2, 7)).toEqual(['접수', '70,000원', '3주', '—', '2주'])
  })

  it('잔량 0 이벤트면 행을 남기고 정정·취소 버튼을 비활성화한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const wrapper = mountView()
    await flushPromises()

    orderUpdate('0000140', { status: 'CANCELLED', cumulativeFilledQuantity: 0, remainingQuantity: 0 })
    await flushPromises()

    expect(cells(wrapper).slice(2, 7)).toEqual(['취소', '70,000원', '3주', '0주', '0주'])
    const buttons = wrapper.findAll('tbody tr')[0]!.findAll('button')
    expect(buttons.map(item => item.text())).toEqual(['가격 정정', '취소'])
    expect(buttons.every(item => item.attributes('disabled') !== undefined)).toBe(true)
  })

  it('대화상자를 연 뒤 받은 잔량 이벤트를 대화상자에 반영한다', async () => {
    unfilled.mockResolvedValue(orderPage([unfilledItem]))
    const wrapper = mountView()
    await flushPromises()
    await wrapper.findAll('tbody tr')[0]!.findAll('button').find(item => item.text() === '취소')!.trigger('click')

    orderUpdate('0000140', { remainingQuantity: 0, cumulativeFilledQuantity: 2 })
    await flushPromises()

    expect(wrapper.find('[role="dialog"] [data-testid="nothing-to-change"]').exists()).toBe(true)
  })
})

describe('접근 오류', () => {
  it('로그인이 만료되면 로그인 화면으로 보낸다', async () => {
    unfilled.mockRejectedValue(new ApiError('AUTH_REQUIRED', '로그인이 필요합니다.', 401))
    vi.mocked(authApi.getSession).mockResolvedValue({ authenticated: false, memberId: null, kiwoomConnectionStatus: null })
    const wrapper = mountView()
    await flushPromises()

    expect(replace).toHaveBeenCalledWith({ name: 'login', query: { next: 'trade' } })
    expect(wrapper.text()).not.toContain('조건에 맞는 미체결 주문이 없습니다.')
  })

  it('계좌 연결이 필요하면 모의투자 연결 설정으로 보낸다', async () => {
    unfilled.mockRejectedValue(new ApiError('KIWOOM_CONNECTION_REQUIRED', '계좌를 연결하세요.', 403))
    vi.mocked(authApi.getSession).mockResolvedValue({ ...connected, kiwoomConnectionStatus: 'DISCONNECTED' })
    mountView()
    await flushPromises()

    expect(replace).toHaveBeenCalledWith({ name: 'kiwoom-connection' })
  })
})
