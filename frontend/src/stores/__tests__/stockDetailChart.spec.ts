import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import type { EventSourceMessage } from 'eventsource-parser'
import { readMemberStream } from '@/api/memberSse'
import { releaseStockDetail, selectStockDetail } from '@/api/stockDetail'
import { getSession } from '@/api/auth'
import { useStockDetailStore } from '@/stores/stockDetail'

vi.mock('@/api/memberSse', () => ({ readMemberStream: vi.fn<typeof readMemberStream>() }))
vi.mock('@/api/stockDetail', () => ({ selectStockDetail: vi.fn<typeof selectStockDetail>(), releaseStockDetail: vi.fn<typeof releaseStockDetail>() }))
vi.mock('@/api/auth', () => ({ getSession: vi.fn<typeof getSession>() }))

let emit: (message: EventSourceMessage) => void
let disconnect: () => void
let detail: ReturnType<typeof useStockDetailStore>
const choice = { stockCode: '005930', interval: 'DAY', rangeMonths: 1 } as const
const bar = { startDate: '2026-12-14', endDate: '2026-12-14', open: 62000, high: 66000, low: 62000,
  close: 65000, volume: 100, status: 'IN_PROGRESS' }
const observedAt = '2026-12-14T06:29:00Z'
const payload = (streamEpoch: string, selectionVersion = 1) => ({ ...choice, streamEpoch, selectionVersion, syncVersion: 1 })
function send(event: string, data: object) {
  emit({ event, data: JSON.stringify(data), id: undefined })
}
function initialQuote(epoch: string, version = 1) {
  send('stock-detail-quote', { ...payload(epoch, version), stockName: '삼성전자', currentPrice: 65000,
    changeAmount: 0, changeRatePercent: null, observedAt })
}
function partialChart(epoch: string, version = 1) {
  send('stock-detail-chart-part', { ...payload(epoch, version), snapshotId: 'first', partCount: 1,
    chartRevision: 1, partIndex: 0, bars: [bar] })
}
function completeChart(epoch: string, version = 1) {
  send('stock-detail-chart-complete', { ...payload(epoch, version), snapshotId: 'first', partCount: 1,
    chartRevision: 1, barCount: 1, observedAt })
}
function open(epoch: string, version = 1) {
  send('stock-detail-stream', { streamEpoch: epoch })
  send('stock-detail-sync', payload(epoch, version))
}

beforeEach(() => {
  setActivePinia(createPinia())
  vi.useFakeTimers()
  vi.mocked(readMemberStream).mockImplementation((_signal, event) => new Promise<void>(resolve => {
    emit = event
    disconnect = resolve
  }))
  vi.mocked(selectStockDetail).mockResolvedValue({ selectionVersion: 1 })
  vi.mocked(releaseStockDetail).mockResolvedValue({ selectionVersion: 1 })
  vi.mocked(getSession).mockResolvedValue({ authenticated: true, memberId: '7', kiwoomConnectionStatus: 'CONNECTED' })
  detail = useStockDetailStore()
  detail.setChoice(choice)
})
afterEach(() => {
  detail.stop()
  vi.clearAllMocks()
  vi.useRealTimers()
})

describe('종목 상세 SSE', () => {
  it('완료 전에는 봉을 노출하지 않고 마감 뒤 변경된 최종 봉을 적용한다', () => {
    open('epoch-a')
    initialQuote('epoch-a')
    partialChart('epoch-a')

    expect(detail.quote?.changeAmount).toBe(0)
    expect(detail.bars).toHaveLength(0)
    completeChart('epoch-a')
    expect(detail.bars).toHaveLength(1)
    send('stock-detail-chart-upsert', { ...payload('epoch-a'), fromRevision: 1, chartRevision: 2,
      observedAt: '2026-12-14T06:31:00Z', bar: { ...bar, status: 'FINAL', close: 65400, volume: 230 } })
    expect(detail.bars[0]).toMatchObject({ status: 'FINAL', close: 65400, volume: 230 })
  })

  it('단절 중 두 값을 유지하고 재연결 이후 각 영역이 따로 복구된다', async () => {
    open('epoch-a')
    initialQuote('epoch-a')
    partialChart('epoch-a')
    completeChart('epoch-a')
    disconnect()
    await flushPromises()
    expect(detail.quoteState).toBe('INTERRUPTED')
    expect(detail.chartState).toBe('INTERRUPTED')
    expect(detail.chartObservedAt).toBe(observedAt)
    await vi.advanceTimersByTimeAsync(1_000)
    open('epoch-b')
    expect(selectStockDetail).toHaveBeenLastCalledWith({ ...choice, streamEpoch: 'epoch-b', selectionVersion: 1 })
    initialQuote('epoch-b')
    expect(detail.quoteState).toBe('READY')
    expect(detail.chartState).toBe('INTERRUPTED')
    partialChart('epoch-b')
    completeChart('epoch-b')
    expect(detail.chartState).toBe('READY')
  })

  it('연결이 끊긴 뒤 권한 만료가 확인되면 보호 데이터를 지운다', async () => {
    open('epoch-a')
    initialQuote('epoch-a')
    partialChart('epoch-a')
    completeChart('epoch-a')
    vi.mocked(getSession).mockResolvedValueOnce({ authenticated: false, memberId: null, kiwoomConnectionStatus: null })
    disconnect()
    await flushPromises()
    expect(detail.quoteState).toBe('ACCESS_LOST')
    expect(detail.quote).toBeUndefined()
    expect(detail.bars).toHaveLength(0)
  })

  it('차트 델타의 판 번호가 건너뛰면 이전 차트를 유지하고 전체 스냅샷을 다시 요청한다', () => {
    open('epoch-a')
    partialChart('epoch-a')
    completeChart('epoch-a')
    send('stock-detail-chart-upsert', { ...payload('epoch-a'), fromRevision: 2, chartRevision: 3,
      observedAt: '2026-12-14T06:31:00Z', bar: { ...bar, close: 90000 } })
    expect(detail.bars[0]?.close).toBe(65000)
    expect(selectStockDetail).toHaveBeenLastCalledWith({ ...choice, streamEpoch: 'epoch-a', selectionVersion: 2 })
  })

  it('A에서 B로 이동한 뒤 늦게 온 A 이벤트를 무시한다', () => {
    open('epoch-a')
    detail.setChoice({ ...choice, stockCode: '000660' })
    initialQuote('epoch-a', 1)
    expect(detail.quote).toBeUndefined()
  })
})
