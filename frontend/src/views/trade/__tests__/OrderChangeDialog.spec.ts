import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/api/errors'
import * as orderApi from '@/api/order'
import OrderChangeDialog, { type OrderChangeKind } from '../OrderChangeDialog.vue'
import { deferred } from './fixtures'

vi.mock('@/api/order', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/order')>(),
  amendOrder: vi.fn<typeof orderApi.amendOrder>(),
  cancelOrder: vi.fn<typeof orderApi.cancelOrder>(),
}))

const amend = vi.mocked(orderApi.amendOrder)
const cancel = vi.mocked(orderApi.cancelOrder)
const target = { orderNumber: '0000140', stockCode: '0001A0', stockName: '테스트 ETN', orderPrice: 70000 }
const accepted = { status: 'ACCEPTED' as const, orderNumber: '0000141' }
const firstKey = 'a1111111-1111-4111-8111-111111111111'
const secondKey = 'b2222222-2222-4222-8222-222222222222'

function dialog(kind: OrderChangeKind = 'AMEND', remainingQuantity = 2) {
  return mount(OrderChangeDialog, {
    props: { kind, target, remainingQuantity },
    global: { stubs: { RouterLink: RouterLinkStub } },
  })
}

type Dialog = ReturnType<typeof dialog>

function button(wrapper: Dialog, text: string) {
  const found = wrapper.findAll('button').find(item => item.text() === text)
  if (!found) throw new Error('버튼을 찾을 수 없습니다: ' + text)
  return found
}

async function enter(wrapper: Dialog, values: { price?: string; quantity?: string }) {
  if (values.price !== undefined) await wrapper.get('[data-testid="change-price"]').setValue(values.price)
  if (values.quantity !== undefined) {
    await wrapper.get('[data-testid="scope-partial"]').setValue(true)
    await wrapper.get('[data-testid="change-quantity"]').setValue(values.quantity)
  }
  await wrapper.get('form').trigger('submit')
}

async function submit(wrapper: Dialog) {
  await wrapper.get('[data-testid="submit-change"]').trigger('click')
  await flushPromises()
}

beforeEach(() => {
  amend.mockReset()
  cancel.mockReset()
  vi.spyOn(crypto, 'randomUUID').mockReturnValueOnce(firstKey).mockReturnValueOnce(secondKey)
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('입력 검증', () => {
  it.each(['', '0', '-1', '1.5', '1e3', '1000000000000'])('가격 %j 는 제출할 수 없다', async (price) => {
    const wrapper = dialog('AMEND')
    await enter(wrapper, { price })
    expect(wrapper.get('#change-price-error').text()).toContain('정수')
    expect(wrapper.find('[data-testid="submit-change"]').exists()).toBe(false)
  })

  it.each(['', '0', '1.5', '3'])('잔량 2주에 일부 수량 %j 는 제출할 수 없다', async (quantity) => {
    const wrapper = dialog('CANCEL', 2)
    await enter(wrapper, { quantity })
    expect(wrapper.get('#change-quantity-error').text()).toBe('1~2 사이의 정수를 입력해 주세요.')
    expect(wrapper.find('[data-testid="submit-change"]').exists()).toBe(false)
  })

  it('가격 입력은 표시된 주문가격으로 시작한다', () => {
    expect((dialog('AMEND').get('[data-testid="change-price"]').element as HTMLInputElement).value).toBe('70000')
  })
})

describe('확인과 제출', () => {
  it('잔량 전부 정정은 확인 단계를 거쳐 수량 0으로 전송한다', async () => {
    amend.mockResolvedValue(accepted)
    const wrapper = dialog('AMEND')
    await enter(wrapper, { price: '70500' })

    const confirmation = wrapper.get('dl').text()
    expect(confirmation).toContain('0000140')
    expect(confirmation).toContain('테스트 ETN (0001A0)')
    expect(confirmation).toContain('잔량 전부')
    expect(confirmation).toContain('70,500원')
    expect(amend).not.toHaveBeenCalled()

    await submit(wrapper)
    expect(amend).toHaveBeenCalledWith('0000140', { stockCode: '0001A0', quantity: 0, price: 70500 }, firstKey, expect.any(Function))
    expect(wrapper.get('[role="status"]').text()).toContain('정정 요청이 접수되었습니다. 새 주문번호 0000141')
    expect(wrapper.text()).not.toContain('완료')
    expect(wrapper.emitted('changed')).toHaveLength(1)
  })

  it('일부 취소는 입력한 수량을 가격 없이 전송한다', async () => {
    cancel.mockResolvedValue(accepted)
    const wrapper = dialog('CANCEL', 2)
    await enter(wrapper, { quantity: '2' })
    expect(wrapper.get('dl').text()).toContain('2주')

    await submit(wrapper)
    expect(cancel).toHaveBeenCalledWith('0000140', { stockCode: '0001A0', quantity: 2 }, firstKey, expect.any(Function))
    expect(wrapper.text()).toContain('취소 요청이 접수되었습니다.')
  })

  it('제출 중에는 다시 제출할 수 없다', async () => {
    const pending = deferred<typeof accepted>()
    cancel.mockReturnValue(pending.promise)
    const wrapper = dialog('CANCEL')
    await enter(wrapper, {})
    await wrapper.get('[data-testid="submit-change"]').trigger('click')

    expect(wrapper.get('[data-testid="submit-change"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-testid="submit-change"]').trigger('click')
    expect(cancel).toHaveBeenCalledTimes(1)
    pending.resolve(accepted)
    await flushPromises()
  })
})

describe('멱등성 키', () => {
  it('전송 전 실패 뒤 같은 내용으로 다시 제출하면 같은 키를 쓴다', async () => {
    cancel.mockRejectedValueOnce(new ApiError('NETWORK_ERROR', '서버에 연결할 수 없습니다.'))
    cancel.mockResolvedValueOnce(accepted)
    const wrapper = dialog('CANCEL')
    await enter(wrapper, {})
    await submit(wrapper)
    expect(wrapper.text()).toContain('취소 요청을 전송하지 못했습니다.')

    await button(wrapper, '다시 제출').trigger('click')
    await submit(wrapper)
    expect(cancel.mock.calls.map(call => call[2])).toEqual([firstKey, firstKey])
  })

  it('확인 단계에서 내용을 바꾸면 새 키를 쓴다', async () => {
    cancel.mockImplementation(async (_, __, ___, onSend) => {
      onSend()
      throw new ApiError('KIWOOM_RATE_LIMIT', '호출 한도', 429)
    })
    const wrapper = dialog('CANCEL', 3)
    await enter(wrapper, { quantity: '1' })
    await submit(wrapper)
    await button(wrapper, '다시 제출').trigger('click')
    await button(wrapper, '수정').trigger('click')
    await enter(wrapper, { quantity: '2' })
    await submit(wrapper)

    expect(cancel.mock.calls.map(call => call[2])).toEqual([firstKey, secondKey])
  })

  it('거절 뒤 다시 편집하면 키를 버린다', async () => {
    amend.mockImplementationOnce(async (_, __, ___, onSend) => {
      onSend()
      throw new ApiError('ORDER_REJECTED', '주문이 거절되었습니다.', 422)
    })
    amend.mockResolvedValueOnce(accepted)
    const wrapper = dialog('AMEND')
    await enter(wrapper, { price: '70500' })
    await submit(wrapper)
    await button(wrapper, '다시 입력').trigger('click')
    await enter(wrapper, { price: '70500' })
    await submit(wrapper)

    expect(amend.mock.calls.map(call => call[2])).toEqual([firstKey, secondKey])
  })
})

describe('입력 중 잔량 변화', () => {
  it('잔량이 0이 되면 처리할 수량이 없다고 안내하고 제출을 막는다', async () => {
    const wrapper = dialog('CANCEL', 2)
    await enter(wrapper, {})
    await wrapper.setProps({ remainingQuantity: 0 })

    expect(wrapper.get('[data-testid="nothing-to-change"]').text()).toContain('정정·취소할 수량이 없습니다')
    expect(wrapper.get('[data-testid="submit-change"]').attributes('disabled')).toBeDefined()
    await wrapper.get('[data-testid="submit-change"]').trigger('click')
    expect(cancel).not.toHaveBeenCalled()
  })

  it('편집 중 잔량이 0이 되면 확인 단계로 넘어갈 수 없다', async () => {
    const wrapper = dialog('AMEND', 2)
    await wrapper.setProps({ remainingQuantity: 0 })
    await wrapper.get('form').trigger('submit')

    expect(wrapper.find('[data-testid="submit-change"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="nothing-to-change"]').exists()).toBe(true)
  })

  it('편집 중 잔량이 입력 수량보다 작아지면 상한을 낮춰 입력 오류로 표시한다', async () => {
    const wrapper = dialog('CANCEL', 3)
    await wrapper.get('[data-testid="scope-partial"]').setValue(true)
    await wrapper.get('[data-testid="change-quantity"]').setValue('3')
    await wrapper.setProps({ remainingQuantity: 2 })

    expect(wrapper.get('#change-quantity-error').text()).toBe('1~2 사이의 정수를 입력해 주세요.')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.find('[data-testid="submit-change"]').exists()).toBe(false)
  })

  it('확인 단계에서 잔량이 확인한 수량보다 작아지면 제출을 막는다', async () => {
    const wrapper = dialog('CANCEL', 3)
    await enter(wrapper, { quantity: '3' })
    await wrapper.setProps({ remainingQuantity: 1 })

    expect(wrapper.get('[data-testid="quantity-exceeds-remaining"]').text()).toContain('1주')
    expect(wrapper.get('[data-testid="submit-change"]').attributes('disabled')).toBeDefined()
  })
})

describe('응답 처리', () => {
  it.each([
    ['ORDER_REJECTED', '주문이 거절되었습니다. 주문 내용을 확인해 주세요.'],
    ['ORDER_NOTHING_TO_CHANGE', '정정·취소할 수량이 없습니다. 주문 내역을 확인해 주세요.'],
    ['ORDER_CHANGE_QUANTITY_EXCEEDED', '정정·취소 가능 수량을 초과했습니다. 남은 수량을 확인해 주세요.'],
  ])('422 %s 는 서버 메시지를 보여 주고 목록 재조회를 알린다', async (code, message) => {
    cancel.mockImplementation(async (_, __, ___, onSend) => {
      onSend()
      throw new ApiError(code, message, 422)
    })
    const wrapper = dialog('CANCEL')
    await enter(wrapper, {})
    await submit(wrapper)

    expect(wrapper.get('[role="alert"]').text()).toContain('취소 거절')
    expect(wrapper.get('[role="alert"]').text()).toContain(message)
    expect(wrapper.emitted('changed')).toHaveLength(1)
  })

  it('결과 미확인은 기존 안내를 보여 주고 자동으로 다시 보내지 않는다', async () => {
    cancel.mockImplementation(async (_, __, ___, onSend) => {
      onSend()
      throw new ApiError('ORDER_RESULT_UNKNOWN', '알 수 없음', 502)
    })
    const wrapper = dialog('CANCEL')
    await enter(wrapper, {})
    await submit(wrapper)
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toContain(orderApi.unknownOrderMessage)
    expect(wrapper.findAll('button').map(item => item.text())).toEqual(['닫기'])
    expect(cancel).toHaveBeenCalledTimes(1)
    expect(wrapper.emitted('unknown')).toEqual([['0000140']])
    expect(wrapper.emitted('changed')).toBeUndefined()
  })

  it('이전 결과가 미확인인 주문이면 내역 확인 안내를 유지한다', () => {
    const wrapper = mount(OrderChangeDialog, {
      props: { kind: 'CANCEL', target, remainingQuantity: 1, previousResultUnknown: true },
      global: { stubs: { RouterLink: RouterLinkStub } },
    })
    expect(wrapper.get('[data-testid="previous-unknown"]').text()).toContain('주문 내역을 먼저 확인')
  })

  it('로그인 만료는 로그인 안내를 보여 준다', async () => {
    cancel.mockRejectedValue(new ApiError('AUTH_REQUIRED', '로그인이 필요합니다.', 401))
    const wrapper = dialog('CANCEL')
    await enter(wrapper, {})
    await submit(wrapper)
    expect(wrapper.findComponent(RouterLinkStub).props('to')).toEqual({ name: 'login', query: { next: 'trade' } })
  })
})
