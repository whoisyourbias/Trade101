import { mount } from '@vue/test-utils'
import { ApiError } from '@/api/errors'
import { createMemoryHistory, createRouter } from 'vue-router'
import { expect, it } from 'vitest'
import type { BalancePage } from '@/types/account'
import PortfolioHoldings from '../PortfolioHoldings.vue'
import {
  codelessHolding, flatHolding, gainHolding, holding, holdingsPage, malformedHolding, unnamedHolding,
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

it('보유수량과 매매가능수량, 부호와 단위를 구분해 표시한다', () => {
  const view = render([holdingsPage([holding])])
  expect(cells(view)).toMatchObject({
    평가손익: '-50,000원', 수익률: '-7.14%', 보유수량: '10주', 매입가: '70,000원',
    매입금액: '700,000원', 평가금액: '650,000원',
  })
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
    .toContain('매매가능수량은 조회 시점 기준 참고값이며 실제 주문 가능 여부는 주문 결과로 확인됩니다.')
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

it('묶음마다 순서와 한국 시간 조회 시각을 구분해 표시한다', () => {
  const view = render([
    holdingsPage([holding], { hasMore: true, nextCursor: 'k1' }),
    holdingsPage([unnamedHolding], { queriedAt: '2026-12-13T00:05:00Z' }),
  ])
  const batches = view.findAll('[data-testid="holdings-batch"]').map((batch) => batch.text())
  expect(batches).toEqual(['1번째 묶음 · 2026-12-13 09:00 KST', '2번째 묶음 · 2026-12-13 09:05 KST'])
  expect(view.findAll('[data-testid="holding-row"]')).toHaveLength(2)
})

it('다음 묶음이 있을 때만 더 보기를 제공하고 요청 중에는 막는다', async () => {
  const more = [holdingsPage([holding], { hasMore: true, nextCursor: 'k1' })]
  const view = render(more)
  await view.get('[data-testid="load-more"]').trigger('click')
  expect(view.emitted('load-next')).toHaveLength(1)
  expect(render(more, { pending: true, loadingNextPage: true })
    .get('[data-testid="load-more"]').attributes('disabled')).toBeDefined()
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
  expect(view.find('[data-testid="load-more"]').exists()).toBe(true)
  expect(view.find('[data-testid="holdings-empty"]').exists()).toBe(false)
})

const more = [holdingsPage([holding], { hasMore: true, nextCursor: 'k1' })]

it('다음 묶음 실패 시 기존 목록을 두고 같은 지점 재시도와 처음부터 다시 조회를 제공한다', async () => {
  const view = render(more, { nextPageError: new ApiError('KIWOOM_UPSTREAM_ERROR', '키움 응답 오류', 502) })
  expect(view.get('[role="alert"]').text()).toBe('키움 응답 오류')
  expect(view.findAll('[data-testid="holding-row"]')).toHaveLength(1)
  expect(view.find('[data-testid="load-more"]').exists()).toBe(false)
  await view.get('[data-testid="retry-next"]').trigger('click')
  await view.get('[data-testid="restart-holdings"]').trigger('click')
  expect(view.emitted('load-next')).toHaveLength(1)
  expect(view.emitted('restart')).toHaveLength(1)
})

it('이어보기 지점이 거절되면 처음부터 다시 조회만 제공하고 이전 조회 표시는 겹치지 않는다', () => {
  const view = render(more, { stale: true, nextPageError: new ApiError('INVALID_INPUT', '잘못된 요청입니다.', 400) })
  expect(view.find('[data-testid="retry-next"]').exists()).toBe(false)
  expect(view.find('[data-testid="restart-holdings"]').exists()).toBe(true)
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
