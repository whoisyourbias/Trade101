import { mount } from '@vue/test-utils'
import { ApiError } from '@/api/errors'
import { createMemoryHistory, createRouter } from 'vue-router'
import { expect, it } from 'vitest'
import type { BalancePage } from '@/types/account'
import PortfolioHoldings from '../PortfolioHoldings.vue'
import { codelessHolding, holding, holdingsPage, malformedHolding, unnamedHolding } from './fixtures'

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

function cells(view: ReturnType<typeof render>, index = 0) {
  const row = view.findAll('[data-testid="holding-row"]')[index]!
  return Object.fromEntries(row.findAll('td').map((cell) => [cell.attributes('data-label'), cell.text()]))
}

it('보유수량과 매매가능수량, 부호와 단위, 코드 앞자리 0, 누락값을 구분해 표시한다', () => {
  const view = render([holdingsPage([holding])])
  expect(cells(view)).toEqual({
    종목명: '삼성전자', 종목코드: '005930', 보유수량: '10주', 매매가능수량: '6주',
    매입가: '70,000원', 현재가: '확인 불가', 매입금액: '700,000원', 평가금액: '650,000원',
    평가손익: '-50,000원', 수익률: '-7.14%',
  })
})

it('종목명이 없으면 확인 불가와 코드를 함께 표시한다', () => {
  const view = render([holdingsPage([unnamedHolding])])
  expect(cells(view)).toMatchObject({ 종목명: '확인 불가', 종목코드: '000660' })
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
  expect(cells(view, 1)).toMatchObject({ 종목명: '코드 없음', 종목코드: '확인 불가' })
  expect(cells(view, 2)).toMatchObject({ 종목명: '형식 오류', 종목코드: '12-34' })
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
