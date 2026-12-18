import { mount } from '@vue/test-utils'
import { ApiError } from '@/api/errors'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, expect, it, vi } from 'vitest'
import type { BalancePage } from '@/types/account'
import PortfolioHoldings from '../PortfolioHoldings.vue'
import {
  codelessHolding, emptyHolding, flatHolding, gainHolding, holding, holdingsPage, malformedHolding, unnamedHolding,
} from './fixtures'

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: { template: '<div />' } },
    { path: '/stocks/:stockCode', name: 'stock-detail', component: { template: '<div />' } },
  ],
})

function render(pages: BalancePage[], props: Record<string, unknown> = {}) {
  return mount(PortfolioHoldings, {
    props: { pages, pending: false, loadingNextPage: false, stale: false, nextPageError: null, ...props },
    global: { plugins: [router] },
  })
}

function row(view: ReturnType<typeof render>, index = 0) {
  return view.findAll('[data-testid="holding-row"]')[index]!
}

function cells(view: ReturnType<typeof render>, index = 0) {
  return Object.fromEntries(row(view, index).findAll('th, td')
    .filter((cell) => cell.attributes('data-label') !== '종목')
    .map((cell) => [cell.attributes('data-label'), cell.text()]))
}

function cell(view: ReturnType<typeof render>, label: string, index = 0) {
  return row(view, index).get(`[data-label="${label}"]`)
}

function name(view: ReturnType<typeof render>, index = 0) {
  return row(view, index).get('[data-testid="holding-name"] .holding-title').text()
}

function code(view: ReturnType<typeof render>, index = 0) {
  return row(view, index).get('[data-testid="holding-code"]').text()
}

it('종목 다음에 손익을 두고 수량과 금액을 이어서 표시한다', () => {
  const view = render([holdingsPage([holding])])
  expect(row(view).findAll('th, td').map((item) => item.attributes('data-label'))).toEqual([
    '종목', '평가손익', '수익률', '보유수량', '매매가능수량', '매입가', '현재가', '매입금액', '평가금액',
  ])
  expect(view.findAll('thead th').map((item) => item.text().replace('*', ''))).toEqual([
    '종목', '평가손익', '수익률', '보유수량', '매매가능수량', '매입가', '현재가', '매입금액', '평가금액',
  ])
  const head = row(view).get('[data-testid="holding-name"]')
  expect(head.element.tagName).toBe('TH')
  expect(head.attributes('scope')).toBe('row')
  expect(name(view)).toBe('삼성전자')
  expect(head.get('.holding-title').attributes('title')).toBe('삼성전자')
  expect(code(view)).toBe('005930')
})

it('보유수량과 매매가능수량, 부호와 단위, 누락값을 구분해 표시한다', () => {
  const view = render([holdingsPage([holding])])
  expect(cells(view)).toEqual({
    평가손익: '-50,000원', 수익률: '-7.14%', 보유수량: '10주', 매매가능수량: '6주*(참고값)', 매입가: '70,000원',
    현재가: '—확인 불가', 매입금액: '700,000원', 평가금액: '650,000원',
  })
})

it('값이 없는 칸은 —로 두고 화면 낭독기에는 확인 불가로 알리며 안내는 종목당 한 번만 표시한다', () => {
  const view = render([holdingsPage([emptyHolding, holding, gainHolding])])
  const values = row(view).findAll('td').filter((item) => item.attributes('data-label') !== '보유수량')
  expect(values).toHaveLength(7)
  for (const value of values) {
    expect(value.get('[aria-hidden="true"]').text()).toBe('—')
    expect(value.get('.sr-only').text()).toBe('확인 불가')
  }
  expect(cell(view, '보유수량').text()).toBe('7주')
  expect(name(view)).toBe('종목명 확인 불가')
  expect(row(view).get('[data-testid="holding-code"] [aria-hidden="true"]').text()).toBe('—')
  expect(row(view).findAll('[data-testid="holding-partial"]')).toHaveLength(1)
  expect(row(view).get('[data-testid="holding-partial"]').text()).toBe('일부 정보를 확인할 수 없습니다')
  expect(row(view, 1).findAll('[data-testid="holding-partial"]')).toHaveLength(1)
  expect(row(view, 2).find('[data-testid="holding-partial"]').exists()).toBe(false)
  expect(row(view).findAll('[aria-hidden="true"]').filter((item) => item.text() === '확인 불가')).toHaveLength(0)
})

it('매매가능수량이 보유수량보다 적으면 참고값 표시와 안내 연결을 둔다', () => {
  const view = render([holdingsPage([holding, gainHolding])])
  const limited = row(view).get('[data-testid="quantity-limited"]')
  expect(limited.attributes('aria-describedby')).toBe('holdings-quantity-note')
  expect(limited.get('[aria-hidden="true"]').text()).toBe('*')
  expect(limited.get('.sr-only').text()).toBe('(참고값)')
  expect(row(view, 1).find('[data-testid="quantity-limited"]').exists()).toBe(false)
  const header = view.findAll('thead th').find((item) => item.text().startsWith('매매가능수량'))!
  expect(header.attributes('aria-describedby')).toBe('holdings-quantity-note')
  const note = view.get('[data-testid="holdings-quantity-note"]')
  expect(note.attributes('id')).toBe('holdings-quantity-note')
  expect(note.text().startsWith('*')).toBe(true)
})

it('손익과 수익률을 부호에 따라 상승·하락색으로 구분하고 0은 중립으로 둔다', () => {
  const view = render([holdingsPage([holding, gainHolding, flatHolding])])
  for (const label of ['평가손익', '수익률']) {
    expect(cell(view, label, 0).classes()).toContain('loss')
    expect(cell(view, label, 1).classes()).toContain('gain')
    expect(cell(view, label, 2).classes()).not.toContain('gain')
    expect(cell(view, label, 2).classes()).not.toContain('loss')
  }
  expect(cells(view, 2)).toMatchObject({ 평가손익: '0원', 수익률: '0%' })
  expect(cell(view, '보유수량', 1).classes()).not.toContain('gain')
})

it('이전 조회 결과에서도 손익 색을 유지한다', () => {
  const view = render([holdingsPage([holding])], { stale: true })
  expect(cell(view, '평가손익').classes()).toContain('loss')
})

it('가로 스크롤은 표에만 적용하고 안내와 버튼은 스크롤 영역 밖에 둔다', () => {
  const inside = (view: ReturnType<typeof render>, testId: string) =>
    view.get(`[data-testid="${testId}"]`).element.closest('.table-scroll') !== null
  const more = render([holdingsPage([holding], { hasMore: true, nextCursor: 'k1' })])
  expect(inside(more, 'holdings-table')).toBe(true)
  expect(inside(more, 'load-more')).toBe(false)
  expect(inside(more, 'holdings-quantity-note')).toBe(false)
  const stale = render([holdingsPage([holding], { hasMore: true, nextCursor: 'k1' })], { stale: true })
  expect(inside(stale, 'holdings-stale')).toBe(false)
  const failed = render([holdingsPage([holding], { hasMore: true, nextCursor: 'k1' })],
    { nextPageError: new ApiError('KIWOOM_UPSTREAM_ERROR', '키움 응답 오류', 502) })
  expect(inside(failed, 'retry-next')).toBe(false)
  expect(inside(failed, 'restart-holdings')).toBe(false)
  for (const [props, testId] of [
    [{ pending: true }, 'holdings-loading'], [{ loadFailed: true }, 'holdings-failed'],
  ] as const) {
    const view = render([], props)
    expect(view.get(`[data-testid="${testId}"]`).element.closest('.table-scroll')).toBeNull()
  }
  expect(render([holdingsPage([])]).get('[data-testid="holdings-empty"]').element.closest('.table-scroll')).toBeNull()
})

it('종목명이 없으면 확인 불가와 코드를 함께 표시한다', () => {
  const view = render([holdingsPage([unnamedHolding])])
  expect(name(view)).toBe('종목명 확인 불가')
  expect(code(view)).toBe('000660')
})

it('양수 손익에는 + 부호를 붙인다', () => {
  const view = render([holdingsPage([{ ...holding, evaluationProfitLoss: 1200, profitRatePercent: 0.5 }])])
  expect(cells(view)).toMatchObject({ 평가손익: '+1,200원', 수익률: '+0.5%' })
})

it('매매가능수량이 조회 시점 참고값임을 안내한다', () => {
  expect(render([holdingsPage([holding])]).text())
    .toContain('* 매매가능수량은 조회 시점 기준 참고값이며 실제 주문 가능 여부는 주문 결과로 확인됩니다.')
})

it('마지막 묶음까지 받고 종목이 없을 때만 보유 종목 없음을 안내한다', () => {
  const done = [holdingsPage([])]
  expect(render(done).find('[data-testid="holdings-empty"]').exists()).toBe(true)
  expect(render(done, { pending: true }).find('[data-testid="holdings-empty"]').exists()).toBe(false)
  expect(render(done, { stale: true }).find('[data-testid="holdings-empty"]').exists()).toBe(false)
  expect(render([holdingsPage([], { hasMore: true, nextCursor: 'k' })])
    .find('[data-testid="holdings-empty"]').exists()).toBe(false)
  expect(render([]).find('[data-testid="holdings-empty"]').exists()).toBe(false)
})

it('두 번째 묶음부터 이어 받은 순서와 한국 시간 조회 시각을 표시한다', () => {
  const view = render([
    holdingsPage([holding], { hasMore: true, nextCursor: 'k1' }),
    holdingsPage([unnamedHolding], { queriedAt: '2026-12-13T00:05:00Z' }),
  ])
  const batches = view.findAll('[data-testid="holdings-batch"]').map((batch) => batch.text())
  expect(batches).toEqual(['추가 조회 1 · 2026-12-13 09:05 KST'])
  expect(view.findAll('[data-testid="holding-row"]')).toHaveLength(2)
  expect(view.text()).not.toContain('묶음')
})

it('첫 묶음만 있으면 구분 행을 두지 않는다', () => {
  const view = render([holdingsPage([holding], { hasMore: true, nextCursor: 'k1' })])
  expect(view.find('[data-testid="holdings-batch"]').exists()).toBe(false)
  expect(view.text()).not.toContain('묶음')
})

it('다음 묶음이 있을 때만 더 보기를 제공하고 요청 중에는 막는다', async () => {
  const more = [holdingsPage([holding], { hasMore: true, nextCursor: 'k1' })]
  const view = render(more)
  await view.get('[data-testid="load-more"]').trigger('click')
  expect(view.emitted('load-next')).toHaveLength(1)
  expect(view.get('[data-testid="load-more"]').text()).toBe('더 보기 · 1종목 표시 중')
  const loading = render(more, { pending: true, loadingNextPage: true }).get('[data-testid="load-more"]')
  expect(loading.attributes('disabled')).toBeDefined()
  expect(loading.text()).toBe('불러오는 중…')
  expect(loading.attributes('aria-busy')).toBe('true')
  const reloading = render(more, { pending: true }).get('[data-testid="load-more"]')
  expect(reloading.attributes('disabled')).toBeDefined()
  expect(reloading.text()).toBe('더 보기 · 1종목 표시 중')
  expect(render([holdingsPage([holding])]).find('[data-testid="load-more"]').exists()).toBe(false)
  expect(render([holdingsPage([holding], { hasMore: true, nextCursor: null })])
    .find('[data-testid="load-more"]').exists()).toBe(false)
  expect(render(more, { stale: true }).find('[data-testid="load-more"]').exists()).toBe(false)
})

it('중간 묶음이 비어도 다음 묶음이 있으면 더 보기를 유지한다', () => {
  const view = render([
    holdingsPage([holding], { hasMore: true, nextCursor: 'k1' }),
    holdingsPage([], { hasMore: true, nextCursor: 'k2' }),
  ])
  expect(view.get('[data-testid="load-more"]').text()).toBe('더 보기 · 1종목 표시 중')
  expect(view.find('[data-testid="holdings-empty"]').exists()).toBe(false)
})

const more = [holdingsPage([holding], { hasMore: true, nextCursor: 'k1' })]

it('다음 묶음 실패 시 기존 목록을 두고 같은 지점 재시도와 처음부터 다시 조회를 제공한다', async () => {
  const view = render(more, { nextPageError: new ApiError('KIWOOM_UPSTREAM_ERROR', '키움 응답 오류', 502) })
  expect(view.get('[role="alert"]').text()).toBe('키움 응답 오류')
  expect(view.findAll('[data-testid="holding-row"]')).toHaveLength(1)
  expect(view.find('[data-testid="load-more"]').exists()).toBe(false)
  expect(view.get('[data-testid="retry-next"]').classes()).toContain('primary')
  expect(view.get('[data-testid="restart-holdings"]').classes()).not.toContain('primary')
  await view.get('[data-testid="retry-next"]').trigger('click')
  await view.get('[data-testid="restart-holdings"]').trigger('click')
  expect(view.emitted('load-next')).toHaveLength(1)
  expect(view.emitted('restart')).toHaveLength(1)
})

it('이어보기 지점이 거절되면 처음부터 다시 조회만 제공하고 이전 조회 표시는 겹치지 않는다', () => {
  const view = render(more, { stale: true, nextPageError: new ApiError('INVALID_INPUT', '잘못된 요청입니다.', 400) })
  expect(view.find('[data-testid="retry-next"]').exists()).toBe(false)
  expect(view.get('[data-testid="restart-holdings"]').classes()).toContain('primary')
  expect(view.find('[data-testid="holdings-stale"]').exists()).toBe(false)
})

it('이전 조회 결과를 표시하고 이어서 더 보기를 막는다', () => {
  const view = render(more, { stale: true })
  expect(view.get('[data-testid="holdings-stale"]').text())
    .toBe('이전 조회 결과입니다. 전체 새로고침으로 최신 잔고를 확인해 주세요.')
  expect(view.findAll('[data-testid="holding-row"]')).toHaveLength(1)
  expect(view.find('[data-testid="load-more"]').exists()).toBe(false)
  expect(view.find('[data-testid="holdings-empty"]').exists()).toBe(false)
})

it('유효한 종목코드를 가진 종목만 상세 화면으로 연결한다', async () => {
  const view = render([holdingsPage([holding, codelessHolding, malformedHolding])])
  const links = view.findAll('[data-testid="holding-link"]')
  expect(links).toHaveLength(1)
  expect(links[0]!.attributes('href')).toBe('/stocks/005930')
  expect(links[0]!.text()).toBe('삼성전자')
  expect(name(view, 1)).toBe('코드 없음')
  expect(name(view, 2)).toBe('형식 오류')
  expect(row(view, 1).get('[data-testid="holding-code"] .sr-only').text()).toBe('확인 불가')
  expect(code(view, 2)).toBe('12-34')
  await links[0]!.trigger('click')
  await router.isReady()
  await new Promise((resolve) => setTimeout(resolve))
  expect(router.currentRoute.value.fullPath).toBe('/stocks/005930')
})

it('묶음이 없을 때 조회 중이나 첫 묶음 실패를 목록 영역에 알린다', () => {
  const loading = render([], { pending: true })
  expect(loading.find('[data-testid="holdings-loading"]').exists()).toBe(true)
  expect(loading.find('[data-testid="holdings-empty"]').exists()).toBe(false)
  const failed = render([], { loadFailed: true })
  expect(failed.find('[data-testid="holdings-failed"]').text())
    .toBe('보유 종목을 불러오지 못했습니다. 계좌 요약에서 잔고를 다시 시도해 주세요.')
  expect(failed.find('[data-testid="holdings-empty"]').exists()).toBe(false)
  expect(failed.find('[data-testid="retry-balance"]').exists()).toBe(false)
  expect(render([holdingsPage([holding])], { pending: true })
    .find('[data-testid="holdings-loading"]').exists()).toBe(false)
  expect(render([holdingsPage([holding])], { loadFailed: true })
    .find('[data-testid="holdings-failed"]').exists()).toBe(false)
})

it('좁은 화면 카드가 쓰는 항목명과 손익 강조 대상을 모든 행에 둔다', () => {
  const view = render([holdingsPage([holding, gainHolding, emptyHolding])])
  for (const item of view.findAll('[data-testid="holding-row"]')) {
    const fields = item.findAll('th, td')
    expect(fields).toHaveLength(9)
    expect(fields.every((field) => !!field.attributes('data-label'))).toBe(true)
    expect(fields.filter((field) => field.classes('profit')).map((field) => field.attributes('data-label')))
      .toEqual(['평가손익', '수익률'])
  }
})

afterEach(() => vi.restoreAllMocks())

it('유효한 종목코드 행의 빈 곳을 누르면 상세 화면으로 한 번 이동한다', async () => {
  const push = vi.spyOn(router, 'push').mockResolvedValue(undefined)
  const view = render([holdingsPage([holding, codelessHolding, malformedHolding])])
  expect(row(view).classes()).toContain('navigable')
  await cell(view, '보유수량').trigger('click')
  expect(push).toHaveBeenCalledTimes(1)
  expect(push).toHaveBeenCalledWith({ name: 'stock-detail', params: { stockCode: '005930' } })
})

it('종목명 링크를 누르면 행 이동을 더하지 않는다', async () => {
  const push = vi.spyOn(router, 'push').mockResolvedValue(undefined)
  const view = render([holdingsPage([holding])])
  await view.get('[data-testid="holding-link"]').trigger('click')
  expect(push).toHaveBeenCalledTimes(1)
})

it('텍스트를 선택 중이면 행을 눌러도 이동하지 않는다', async () => {
  const push = vi.spyOn(router, 'push').mockResolvedValue(undefined)
  vi.spyOn(window, 'getSelection').mockReturnValue({ toString: () => '삼성' } as Selection)
  const view = render([holdingsPage([holding])])
  await cell(view, '보유수량').trigger('click')
  expect(push).not.toHaveBeenCalled()
})

it('유효하지 않은 종목코드 행은 누를 수 없고 행에는 키보드 초점을 두지 않는다', async () => {
  const push = vi.spyOn(router, 'push').mockResolvedValue(undefined)
  const view = render([holdingsPage([holding, codelessHolding, malformedHolding])])
  for (const index of [1, 2]) {
    expect(row(view, index).classes()).not.toContain('navigable')
    await cell(view, '보유수량', index).trigger('click')
  }
  expect(push).not.toHaveBeenCalled()
  expect(view.findAll('[data-testid="holding-row"]').every((item) => item.attributes('tabindex') === undefined))
    .toBe(true)
})
