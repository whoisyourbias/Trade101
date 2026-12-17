import { flushPromises } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import type { EventSourceMessage } from 'eventsource-parser'
import { readMemberStream } from '@/api/memberSse'
import { releaseStockDetail, requestStockHistory, retryStockCorrection, selectStockDetail } from '@/api/stockDetail'
import { getSession } from '@/api/auth'
import { useStockDetailStore } from '@/stores/stockDetail'
import type { Bar, StockChoice } from '@/types/stockDetail'

vi.mock('@/api/memberSse', () => ({ readMemberStream: vi.fn<typeof readMemberStream>() }))
vi.mock('@/api/stockDetail', () => ({ selectStockDetail: vi.fn<typeof selectStockDetail>(), releaseStockDetail: vi.fn<typeof releaseStockDetail>(), requestStockHistory: vi.fn<typeof requestStockHistory>(), retryStockCorrection: vi.fn<typeof retryStockCorrection>() }))
vi.mock('@/api/auth', () => ({ getSession: vi.fn<typeof getSession>() }))

let emit: (message: EventSourceMessage) => void
let detail: ReturnType<typeof useStockDetailStore>
const observedAt = '2026-12-14T06:29:00Z'
const preset: StockChoice = { stockCode: '005930', interval: 'DAY', rangeMonths: 1 }

function day(date: string): Bar {
  return { startDate: date, endDate: date, open: 100, high: 101, low: 99, close: 100, volume: 1, status: 'FINAL' }
}
function daysBefore(date: string, count: number) {
  const end = Date.parse(date + 'T00:00:00Z')
  return Array.from({ length: count }, (_, index) => day(new Date(end - (count - index) * 86_400_000).toISOString().slice(0, 10)))
}
const today = day('2026-12-14')

function send(event: string, data: object) {
  emit({ event, data: JSON.stringify(data), id: undefined })
}
function envelope(choice: StockChoice, syncVersion = 1) {
  return { ...choice, streamEpoch: 'epoch', selectionVersion: 1, syncVersion }
}
function openChart(choice: StockChoice, metadata: object, rows: Bar[] = [today], syncVersion = 1) {
  send('stock-detail-sync', envelope(choice, syncVersion))
  const head = { ...envelope(choice, syncVersion), snapshotId: 'head-' + syncVersion, chartRevision: 1, partCount: 1 }
  send('stock-detail-chart-part', { ...head, partIndex: 0, bars: rows })
  send('stock-detail-chart-complete', { ...head, barCount: rows.length, observedAt, ...metadata })
}
function history(choice: StockChoice, before: string, rows: Bar[], metadata: object = {}) {
  const page = { ...envelope(choice), snapshotId: 'page-' + before, chartRevision: 0, partCount: 1, before }
  send('stock-detail-history-part', { ...page, partIndex: 0, bars: rows })
  send('stock-detail-history-complete', { ...page, barCount: rows.length, observedAt, ...metadata })
}
function select(choice: StockChoice) {
  detail.setChoice(choice)
  send('stock-detail-stream', { streamEpoch: 'epoch' })
}

beforeEach(() => {
  setActivePinia(createPinia())
  vi.useFakeTimers()
  vi.setSystemTime(new Date(observedAt))
  vi.mocked(readMemberStream).mockImplementation((signal, event) => new Promise<void>(resolve => {
    emit = event
    signal.addEventListener('abort', () => resolve(), { once: true })
  }))
  vi.mocked(selectStockDetail).mockResolvedValue({ selectionVersion: 1 })
  vi.mocked(requestStockHistory).mockResolvedValue({ selectionVersion: 1 })
  vi.mocked(releaseStockDetail).mockResolvedValue({ selectionVersion: 1 })
  vi.mocked(getSession).mockResolvedValue({ authenticated: true, memberId: '7', kiwoomConnectionStatus: 'CONNECTED' })
  detail = useStockDetailStore()
})
afterEach(() => {
  detail.stop()
  vi.clearAllMocks()
  vi.useRealTimers()
})

describe('지표 계산용 이전 봉', () => {
  it('선택 기간을 채운 뒤 한 번 요청하고 받은 봉은 표시 이력과 따로 보관한다', () => {
    select(preset)
    openChart(preset, { nextBefore: '2026-11-14' })

    expect(requestStockHistory).toHaveBeenCalledTimes(1)
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, '2026-11-14', 'before', undefined, 'CONTEXT')
    expect(detail.historyState).toBe('idle')

    const context = daysBefore('2026-11-14', 130)
    history(preset, '2026-11-14', context, { nextBefore: '2026-04-14' })

    expect(detail.contextBars).toEqual(context)
    expect(detail.bars).toEqual([today])
    expect(detail.historyState).toBe('idle')
    expect(requestStockHistory).toHaveBeenCalledTimes(1)
  })

  it('첫 스냅숏에 과거 위치가 없어도 포기하지 않고 다음 스냅숏이 위치를 주면 그때 요청한다', () => {
    select(preset)
    const head = { ...envelope(preset), chartRevision: 1, partCount: 1 }
    send('stock-detail-sync', envelope(preset))
    send('stock-detail-chart-part', { ...head, snapshotId: 'first', partIndex: 0, bars: [today] })
    send('stock-detail-chart-complete', { ...head, snapshotId: 'first', barCount: 1, observedAt })

    expect(requestStockHistory).not.toHaveBeenCalled()

    send('stock-detail-chart-part', { ...head, snapshotId: 'second', chartRevision: 2, partIndex: 0, bars: [today] })
    send('stock-detail-chart-complete', { ...head, snapshotId: 'second', chartRevision: 2, barCount: 1, observedAt, nextBefore: '2026-11-14' })

    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, '2026-11-14', 'before', undefined, 'CONTEXT')
  })

  it('119봉이 모자라면 다음 위치로 이어 받고 빈 페이지가 오면 더 요청하지 않는다', () => {
    select(preset)
    openChart(preset, { nextBefore: '2026-11-14' })
    history(preset, '2026-11-14', daysBefore('2026-11-14', 100), { nextBefore: '2026-08-06' })

    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, '2026-08-06', 'before', undefined, 'CONTEXT')
    history(preset, '2026-08-06', [], { nextBefore: '2026-01-06' })

    expect(detail.contextBars).toHaveLength(100)
    expect(requestStockHistory).toHaveBeenCalledTimes(2)
  })

  it('프리셋에서 과거로 이동하면 계산용 봉을 요청 없이 표시 이력으로 옮기고 다음 과거 조회를 이어간다', () => {
    select(preset)
    openChart(preset, { nextBefore: '2026-11-14' })
    const context = daysBefore('2026-11-14', 130)
    history(preset, '2026-11-14', context, { nextBefore: '2026-04-14' })

    detail.loadEarlier()

    expect(requestStockHistory).toHaveBeenCalledTimes(1)
    expect(detail.bars).toEqual([...context, today])
    expect(detail.contextBars).toEqual([])
    expect(detail.historyState).toBe('idle')
    detail.loadEarlier()
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, '2026-04-14')
  })

  it('계산용 요청 중 과거로 이동하면 응답을 기다렸다가 표시 이력으로 옮긴다', () => {
    select(preset)
    openChart(preset, { nextBefore: '2026-11-14' })

    detail.loadEarlier()
    expect(detail.historyState).toBe('loading')
    const context = daysBefore('2026-11-14', 130)
    history(preset, '2026-11-14', context, { nextBefore: '2026-04-14' })

    expect(detail.bars).toEqual([...context, today])
    expect(detail.historyState).toBe('idle')
    expect(requestStockHistory).toHaveBeenCalledTimes(1)
  })

  it('지정 기간은 시작일에서 표시 이력이 끝나도 가장 오래된 표시 봉부터 계산용 봉을 받고 표시로 옮기지 않는다', () => {
    const dated: StockChoice = { ...preset, startDate: '2026-11-02', endDate: '2026-12-14' }
    const shown = [day('2026-11-02'), today]
    select(dated)
    openChart(dated, {}, shown)

    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, '2026-11-02', 'before', undefined, 'CONTEXT')
    const context = daysBefore('2026-11-02', 130)
    history(dated, '2026-11-02', context, { nextBefore: '2026-04-01' })
    detail.loadEarlier()

    expect(detail.contextBars).toEqual(context)
    expect(detail.bars).toEqual(shown)
    expect(detail.historyState).toBe('idle')
    expect(requestStockHistory).toHaveBeenCalledTimes(1)
  })

  it('실패하면 표시 이력 상태를 바꾸지 않고 새 동기화 판에서 다시 요청한다', async () => {
    select(preset)
    openChart(preset, { nextBefore: '2026-11-14' })
    send('stock-detail-history-error', { ...envelope(preset), before: '2026-11-14' })

    expect(detail.historyState).toBe('idle')
    expect(detail.contextBars).toEqual([])
    await vi.advanceTimersByTimeAsync(13_000)
    expect(requestStockHistory).toHaveBeenCalledTimes(1)

    openChart(preset, { nextBefore: '2026-11-14' }, [today], 2)
    expect(requestStockHistory).toHaveBeenCalledTimes(2)
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 2, '2026-11-14', 'before', undefined, 'CONTEXT')
  })

  it('응답이 12초 안에 끝나지 않으면 포기하고 과거 조회 오류를 표시하지 않는다', async () => {
    select(preset)
    openChart(preset, { nextBefore: '2026-11-14' })
    await flushPromises()

    await vi.advanceTimersByTimeAsync(12_000)

    expect(detail.historyState).toBe('idle')
    detail.loadEarlier()
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, '2026-11-14')
  })

  it('1초봉은 계산용 봉을 요청하지 않고 종목·주기를 바꾸면 보관한 봉을 비운다', () => {
    select(preset)
    openChart(preset, { nextBefore: '2026-11-14' })
    history(preset, '2026-11-14', daysBefore('2026-11-14', 130), { nextBefore: '2026-04-14' })
    expect(detail.contextBars).toHaveLength(130)

    const seconds: StockChoice = { ...preset, interval: 'SECOND' }
    select(seconds)
    expect(detail.contextBars).toEqual([])
    const tick = { ...today, time: observedAt }
    openChart(seconds, { nextBeforeTime: observedAt }, [tick])

    expect(requestStockHistory).toHaveBeenCalledTimes(1)
  })
})
