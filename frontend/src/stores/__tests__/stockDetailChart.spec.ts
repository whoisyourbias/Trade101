import { flushPromises } from '@vue/test-utils'
import { isProxy, watch } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import type { EventSourceMessage } from 'eventsource-parser'
import { ApiError } from '@/api/errors'
import { readMemberStream } from '@/api/memberSse'
import { releaseStockDetail, requestStockHistory, retryStockCorrection, selectStockDetail } from '@/api/stockDetail'
import { getSession } from '@/api/auth'
import { useStockDetailStore } from '@/stores/stockDetail'

vi.mock('@/api/memberSse', () => ({ readMemberStream: vi.fn<typeof readMemberStream>() }))
vi.mock('@/api/stockDetail', () => ({ selectStockDetail: vi.fn<typeof selectStockDetail>(), releaseStockDetail: vi.fn<typeof releaseStockDetail>(), requestStockHistory: vi.fn<typeof requestStockHistory>(), retryStockCorrection: vi.fn<typeof retryStockCorrection>() }))
vi.mock('@/api/auth', () => ({ getSession: vi.fn<typeof getSession>() }))

let emit: (message: EventSourceMessage) => void
let disconnect: () => void
let heartbeat: () => void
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
  sessionStorage.clear()
  setActivePinia(createPinia())
  vi.useFakeTimers()
  vi.setSystemTime(new Date(observedAt))
  vi.mocked(readMemberStream).mockImplementation((signal, event, activity) => new Promise<void>(resolve => {
    emit = event
    heartbeat = activity
    disconnect = resolve
    signal.addEventListener('abort', () => resolve(), { once: true })
  }))
  vi.mocked(selectStockDetail).mockResolvedValue({ selectionVersion: 1 })
  vi.mocked(requestStockHistory).mockResolvedValue({ selectionVersion: 1 })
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

  it('과거 요청 실패를 재시도하고 새 판의 빈 스냅샷에서 이전 과거 봉을 함께 지운다', () => {
    const first = payload('epoch-a')
    const oldBar = { ...bar, startDate: '2026-12-12', endDate: '2026-12-12', close: 2_650_000 }
    const before = '2026-12-13'
    open('epoch-a')
    partialChart('epoch-a')
    send('stock-detail-chart-complete', { ...first, snapshotId: 'first', partCount: 1,
      chartRevision: 1, barCount: 1, observedAt, nextBefore: before })
    detail.loadEarlier()
    send('stock-detail-history-error', { ...first, before })
    expect(detail.historyState).toBe('error')
    expect(detail.bars).toEqual([bar])
    detail.loadEarlier()
    const older = { ...first, snapshotId: 'older', chartRevision: 0, partCount: 1 }
    send('stock-detail-history-part', { ...older, partIndex: 0, bars: [oldBar] })
    send('stock-detail-history-complete', { ...older, before, barCount: 1, observedAt })
    expect(detail.bars).toEqual([oldBar, bar])

    const replacement = { ...first, syncVersion: 2 }
    send('stock-detail-sync', replacement)
    send('stock-detail-history-part', { ...older, partIndex: 0, bars: [oldBar] })
    expect(detail.bars).toEqual([oldBar, bar])
    send('stock-detail-chart-complete', { ...replacement, snapshotId: 'empty',
      chartRevision: 1, partCount: 0, barCount: 0, observedAt })
    expect(detail.bars).toEqual([])
    expect(detail.chartState).toBe('EMPTY')
  })

  it('heartbeat 뒤 45초를 다시 세고 지터 안에서 연결 한 개만 다시 연다', async () => {
    const random = vi.spyOn(Math, 'random').mockReturnValue(0.5)
    try {
      open('epoch-a')
      initialQuote('epoch-a')
      await vi.advanceTimersByTimeAsync(44_999)
      heartbeat()
      await vi.advanceTimersByTimeAsync(44_999)
      expect(detail.quoteState).toBe('READY')
      expect(readMemberStream).toHaveBeenCalledTimes(1)
      await vi.advanceTimersByTimeAsync(1)
      expect(detail.quoteState).toBe('INTERRUPTED')
      expect(detail.quote?.observedAt).toBe(observedAt)
      await vi.advanceTimersByTimeAsync(749)
      expect(readMemberStream).toHaveBeenCalledTimes(1)
      await vi.advanceTimersByTimeAsync(1)
      expect(readMemberStream).toHaveBeenCalledTimes(2)
      expect(vi.mocked(readMemberStream).mock.lastCall?.[3]).toBe('epoch-a')
    } finally {
      random.mockRestore()
    }
  })

  it('현재 선택이 409 충돌로 거부되어도 회원 SSE 자체를 다시 열지 않는다', async () => {
    vi.mocked(selectStockDetail).mockRejectedValueOnce(new ApiError('STOCK_DETAIL_SELECTION_CONFLICT', 'conflict', 409))
    send('stock-detail-stream', { streamEpoch: 'epoch-a' })
    await flushPromises()
    expect(detail.quoteState).toBe('TEMPORARY_FAILURE')
    expect(readMemberStream).toHaveBeenCalledTimes(1)
    detail.retry()
    expect(selectStockDetail).toHaveBeenLastCalledWith({ ...choice, streamEpoch: 'epoch-a', selectionVersion: 2 })
  })

  it('키움 준비 중 409는 같은 선택으로 재시도하고 화면의 현재 구독을 유지한다', async () => {
    vi.mocked(selectStockDetail).mockRejectedValueOnce(new ApiError('REALTIME_SUBSCRIPTION_NOT_READY', 'pending', 409))
    send('stock-detail-stream', { streamEpoch: 'epoch-a' })
    await flushPromises()
    await vi.advanceTimersByTimeAsync(500)
    expect(selectStockDetail).toHaveBeenCalledTimes(2)
    expect(selectStockDetail).toHaveBeenLastCalledWith({ ...choice, streamEpoch: 'epoch-a', selectionVersion: 1 })
    expect(readMemberStream).toHaveBeenCalledTimes(1)
  })

  it('교체된 스트림의 409는 마지막 값을 유지하고 새 연결에서 선택을 다시 등록한다', async () => {
    open('epoch-a')
    initialQuote('epoch-a')
    partialChart('epoch-a')
    completeChart('epoch-a')
    vi.mocked(selectStockDetail).mockRejectedValueOnce(new ApiError('STOCK_DETAIL_STREAM_STALE', 'stale', 409))
    detail.retry()
    await flushPromises()
    expect(detail.chartState).toBe('INTERRUPTED')
    expect(detail.bars).toEqual([bar])
    await vi.advanceTimersByTimeAsync(1_000)
    open('epoch-b')
    expect(selectStockDetail).toHaveBeenLastCalledWith({ ...choice, streamEpoch: 'epoch-b', selectionVersion: 1 })
  })

  it('상세 선택 응답이 401이면 이전 데이터를 제거한다', async () => {
    open('epoch-a')
    initialQuote('epoch-a')
    partialChart('epoch-a')
    completeChart('epoch-a')
    vi.mocked(selectStockDetail).mockRejectedValueOnce(new ApiError('AUTH_REQUIRED', 'expired', 401))
    detail.retry()
    await flushPromises()
    expect(detail.quote).toBeUndefined()
    expect(detail.bars).toEqual([])
    expect(detail.quoteState).toBe('ACCESS_LOST')
    expect(detail.chartState).toBe('ACCESS_LOST')
  })

  it('다른 탭이 스트림을 계속 점유하면 두 번 재시도 후 멈춘다', async () => {
    const occupied = new ApiError('SSE_CONNECTION_EXISTS', 'occupied', 409)
    detail.stop()
    vi.mocked(readMemberStream).mockClear().mockRejectedValue(occupied)
    detail.setChoice(choice)
    await flushPromises()
    await vi.advanceTimersByTimeAsync(10_000)
    expect(readMemberStream).toHaveBeenCalledTimes(3)
    await vi.advanceTimersByTimeAsync(50_000)
    expect(readMemberStream).toHaveBeenCalledTimes(3)
    expect(detail.chartState).toBe('INTERRUPTED')
  })

  it('페이지가 새로 만들어진 뒤 탭의 이전 스트림으로 재개를 요청한다', () => {
    const epoch = '96e6a56b-3053-4166-8b0a-7e3a54106cda'
    open(epoch)
    detail.stop()
    setActivePinia(createPinia())
    detail = useStockDetailStore()
    detail.setChoice(choice)
    expect(vi.mocked(readMemberStream).mock.lastCall?.[3]).toBe(epoch)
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

  it('과거 봉은 완료 프레임을 받은 뒤에만 붙이고 현재 봉은 계속 갱신한다', () => {
    open('epoch-a')
    partialChart('epoch-a')
    const before = '2026-11-14'
    send('stock-detail-chart-complete', { ...payload('epoch-a'), snapshotId: 'first',
      partCount: 1, chartRevision: 1, barCount: 1, observedAt, nextBefore: before })
    detail.loadEarlier()
    detail.loadEarlier()
    // 선택 기간을 채운 직후 같은 위치의 지표 계산용 요청이 먼저 나가고, 과거 이동은 그 결과를 표시 이력으로 옮긴다.
    expect(requestStockHistory).toHaveBeenCalledTimes(1)
    expect(requestStockHistory).toHaveBeenCalledWith(expect.objectContaining({ streamEpoch: 'epoch-a' }), 1, before,
      'before', undefined, 'CONTEXT')
    expect(detail.historyState).toBe('loading')
    const old = { ...bar, startDate: '2026-10-14', endDate: '2026-10-14' }
    const page = { ...payload('epoch-a'), snapshotId: 'page', partCount: 1, chartRevision: 0, before }
    send('stock-detail-history-part', { ...page, partIndex: 0, bars: [old] })
    expect(detail.bars.map(item => item.startDate)).toEqual([bar.startDate])
    send('stock-detail-chart-upsert', { ...payload('epoch-a'), fromRevision: 1, chartRevision: 2,
      observedAt, bar: { ...bar, close: 65400 } })
    send('stock-detail-history-complete', { ...page, barCount: 1, observedAt })
    expect(detail.bars.map(item => item.startDate)).toEqual([old.startDate, bar.startDate])
    expect(detail.bars[1]?.close).toBe(65400)
    expect(detail.historyState).toBe('end')
    expect(detail.historyBoundaryReached).toBe(false)
  })

  it('같은 날짜 커서를 가진 새 동기화 판에서는 새 판 번호로 요청하고 이전 오류를 무시한다', async () => {
    const before = '2026-11-14'
    let rejectOld: (error: Error) => void = () => {}
    vi.mocked(requestStockHistory).mockImplementationOnce(() => new Promise((_, reject) => {
      rejectOld = reject
    }))
    const first = { ...payload('epoch-a'), snapshotId: 'first', partCount: 1, chartRevision: 1,
      barCount: 1, observedAt, nextBefore: before }
    open('epoch-a')
    partialChart('epoch-a')
    send('stock-detail-chart-complete', first)
    detail.loadEarlier()

    send('stock-detail-sync', { ...first, syncVersion: 3 })
    send('stock-detail-chart-part', { ...first, syncVersion: 3, partIndex: 0, bars: [bar] })
    send('stock-detail-chart-complete', { ...first, syncVersion: 3 })
    detail.loadEarlier()
    rejectOld(new ApiError('STOCK_DETAIL_SELECTION_CONFLICT', 'old sync', 409))
    await flushPromises()

    expect(vi.mocked(requestStockHistory).mock.calls.map(([, syncVersion, cursor]) => [syncVersion, cursor]))
      .toEqual([[1, before], [3, before]])
    expect(detail.historyState).toBe('loading')
  })

  it('정정 실패를 독립적으로 재시도하고 기존 값과 확인 시각을 유지한다', () => {
    open('epoch-a')
    partialChart('epoch-a')
    completeChart('epoch-a')
    vi.mocked(retryStockCorrection).mockResolvedValue({ selectionVersion: 1 })
    const status = { ...payload('epoch-a'), operation: 'CORRECTION', operationId: 'adjusted-1',
      from: '2026-12-13T15:00:00Z', through: '2026-12-14T15:00:00Z' }
    send('stock-detail-chart-availability', { ...status, reason: 'CORRECTION_FAILED' })
    expect(detail.correctionFailed).toBe(true)
    detail.retryCorrection()
    expect(retryStockCorrection).toHaveBeenLastCalledWith(expect.any(Object), 1)
    expect(detail.bars).toEqual([bar])
    expect(detail.chartObservedAt).toBe(observedAt)
    send('stock-detail-chart-availability', { ...status, operation: 'GAP_FILL', reason: 'READY' })
    expect(detail.correctionFailed).toBe(true)
  })

  it('A에서 B로 이동한 뒤 늦게 온 A 이벤트를 무시한다', () => {
    open('epoch-a')
    detail.setChoice({ ...choice, stockCode: '000660' })
    initialQuote('epoch-a', 1)
    expect(detail.quote).toBeUndefined()
  })
})

describe('1초봉 이력', () => {
  const seconds = { ...choice, interval: 'SECOND' } as const
  const at = (time: string) => ({ ...bar, time, status: 'FINAL' })

  function reclaimVisitedPage(current: object, beforeTime: string, older: string) {
    detail.loadEarlier()
    const page = { ...current, snapshotId: 'visited', chartRevision: 0, partCount: 1, beforeTime }
    send('stock-detail-history-part', { ...page, partIndex: 0, bars: [at(older)] })
    send('stock-detail-history-complete', { ...page, barCount: 1, observedAt, nextBeforeTime: older })
    detail.historyBudgetExceeded = true
    detail.releaseHistoryAwayFromLatest()
  }

  it('이력과 최신 봉을 개별 프록시 없이 보관하고 완료된 변경만 화면에 알린다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    send('stock-detail-sync', current)
    const head = { ...current, snapshotId: 'head', chartRevision: 1, partCount: 1 }
    send('stock-detail-chart-part', { ...head, partIndex: 0, bars: [at(observedAt)] })
    send('stock-detail-chart-complete', { ...head, barCount: 1, observedAt, nextBeforeTime: observedAt })
    const latest = detail.bars[0]
    const changed = vi.fn<() => void>()
    const stop = watch(() => detail.bars, changed, { flush: 'sync' })
    try {
      detail.loadEarlier()
      const page = { ...current, snapshotId: 'past', chartRevision: 0, partCount: 1, beforeTime: observedAt }
      send('stock-detail-history-part', { ...page, partIndex: 0, bars: [at('2026-12-14T06:28:59Z')] })
      expect(changed).not.toHaveBeenCalled()
      send('stock-detail-history-complete', { ...page, barCount: 1, observedAt })
      expect(changed).toHaveBeenCalledTimes(1)
      const merged = detail.bars
      expect(merged).toHaveLength(2)
      expect(merged.some(isProxy)).toBe(false)
      expect(merged[1]).toBe(latest)

      send('stock-detail-chart-upsert', { ...current, fromRevision: 1, chartRevision: 2,
        observedAt, bar: { ...at(observedAt), close: 65400, volume: 230 } })
      expect(changed).toHaveBeenCalledTimes(2)
      expect(detail.bars[0]).toBe(merged[0])
      expect(merged[1]).toMatchObject({ close: 65000, volume: 100 })
      expect(detail.bars[1]).toMatchObject({ close: 65400, volume: 230 })
    } finally {
      stop()
    }
  })

  it('같은 날의 중간 누락 초를 병합해도 과거 커서를 유지한다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    send('stock-detail-sync', current)
    const early = '2026-12-14T06:28:56Z'
    const gap = '2026-12-14T06:28:57Z'
    const late = '2026-12-14T06:28:58Z'
    send('stock-detail-chart-part', { ...current, snapshotId: 'head', chartRevision: 1, partCount: 1,
      partIndex: 0, bars: [at(early), at(late)] })
    send('stock-detail-chart-complete', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, barCount: 2, observedAt, nextBeforeTime: early })
    send('stock-detail-chart-availability', { ...current, operation: 'GAP_FILL', operationId: 'gap-a',
      gapId: 'gap-a', reason: 'FILLING_GAP', from: gap, through: late })
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, 'gap-a', 'gapId')
    send('stock-detail-history-part', { ...current, gapId: 'gap-a', snapshotId: 'fill', chartRevision: 0,
      partCount: 1, partIndex: 0, bars: [at(gap)] })
    send('stock-detail-history-complete', { ...current, gapId: 'gap-a', gapResult: 'RESOLVED',
      snapshotId: 'fill', chartRevision: 0, partCount: 1, barCount: 1, observedAt })
    expect(detail.bars.map(item => item.time)).toEqual([early, gap, late])
    detail.loadEarlier()
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, early, 'beforeTime')
  })

  it('큰 간극의 이어받기에서 같은 gapId로 페이지마다 값을 붙인다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    send('stock-detail-sync', current)
    const older = '2026-12-14T06:24:57Z'
    const newer = '2026-12-14T06:28:57Z'
    const emitted = { ...current, gapId: 'wide-gap', chartRevision: 0, partCount: 1 }
    send('stock-detail-chart-availability', { ...current, operation: 'GAP_FILL', operationId: 'wide-gap',
      gapId: 'wide-gap', reason: 'FILLING_GAP', from: older, through: observedAt })
    send('stock-detail-history-part', { ...emitted, snapshotId: 'page-a', partIndex: 0, bars: [at(newer)] })
    send('stock-detail-history-complete', { ...emitted, snapshotId: 'page-a', barCount: 1, observedAt,
      gapNextBefore: newer })
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, 'wide-gap', 'gapId', newer)

    send('stock-detail-history-error', { ...current, gapId: 'wide-gap' })
    expect(detail.historyState).toBe('loading')
    send('stock-detail-history-part', { ...emitted, gapBefore: newer, snapshotId: 'page-b', partIndex: 0, bars: [at(older)] })
    send('stock-detail-history-complete', { ...emitted, gapBefore: newer, snapshotId: 'page-b',
      gapResult: 'RESOLVED', barCount: 1, observedAt })
    expect(detail.bars.map(item => item.time)).toEqual([older, newer])
  })

  it('사용자가 과거 경계에 도달하면 진행 중인 간극의 다음 페이지보다 과거 요청을 먼저 보낸다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    send('stock-detail-sync', current)
    const beforeTime = '2026-12-14T06:28:56Z'
    const gapBefore = '2026-12-14T06:28:58Z'
    send('stock-detail-chart-part', { ...current, snapshotId: 'head', chartRevision: 1, partCount: 1,
      partIndex: 0, bars: [at(beforeTime), at(observedAt)] })
    send('stock-detail-chart-complete', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, barCount: 2, observedAt, nextBeforeTime: beforeTime })
    send('stock-detail-chart-availability', { ...current, operation: 'GAP_FILL', operationId: 'gap',
      gapId: 'gap', reason: 'FILLING_GAP', from: beforeTime, through: observedAt })

    detail.loadEarlier()
    detail.loadEarlier()
    expect(requestStockHistory).toHaveBeenCalledTimes(1)
    send('stock-detail-history-complete', { ...current, gapId: 'gap', gapNextBefore: gapBefore,
      snapshotId: 'gap-a', chartRevision: 0, partCount: 0, barCount: 0, observedAt })
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, beforeTime, 'beforeTime')

    send('stock-detail-history-complete', { ...current, beforeTime, snapshotId: 'past', chartRevision: 0,
      partCount: 0, barCount: 0, observedAt, endReason: 'RETENTION_BOUNDARY' })
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, 'gap', 'gapId', gapBefore)
  })

  it('화면과 겹치는 간극을 진행 중이던 화면 밖 간극의 다음 페이지보다 먼저 확인한다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    send('stock-detail-sync', current)
    const from = '2026-12-14T06:28:00Z'
    const through = '2026-12-14T06:28:59Z'
    const oldPosition = '2026-12-14T06:09:00Z'
    const head = { ...current, snapshotId: 'head', chartRevision: 1, partCount: 1 }
    send('stock-detail-chart-part', { ...head, partIndex: 0, bars: [at(from), at(through)] })
    send('stock-detail-chart-complete', { ...head, barCount: 2, observedAt, nextBeforeTime: from })
    send('stock-detail-chart-availability', { ...current, operation: 'GAP_FILL', operationId: 'outside',
      gapId: 'outside', reason: 'FILLING_GAP', from: '2026-12-14T06:00:00Z', through: '2026-12-14T06:10:00Z' })
    detail.recordVisibleStart(from, through)
    send('stock-detail-chart-availability', { ...current, operation: 'GAP_FILL', operationId: 'visible',
      gapId: 'visible', reason: 'FILLING_GAP', from, through })

    send('stock-detail-history-complete', { ...current, gapId: 'outside', snapshotId: 'outside-page',
      chartRevision: 0, partCount: 0, barCount: 0, observedAt, gapNextBefore: oldPosition })
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, 'visible', 'gapId')
    send('stock-detail-history-complete', { ...current, gapId: 'visible', snapshotId: 'visible-page',
      chartRevision: 0, partCount: 0, barCount: 0, observedAt, gapResult: 'RESOLVED' })
    expect(requestStockHistory).toHaveBeenCalledTimes(2)
    detail.recordVisibleStart('2026-12-14T06:04:00Z', oldPosition)
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, 'outside', 'gapId', oldPosition)
  })

  it('다음 페이지를 선택할 때 반전 후의 탐색 목표와 겹치는 간극을 먼저 확인한다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    send('stock-detail-sync', current)
    const left = { from: '2026-12-14T06:05:00Z', through: '2026-12-14T06:10:00Z' }
    const right = { from: '2026-12-14T06:25:00Z', through: '2026-12-14T06:28:00Z' }
    function announce(gapId: string, range: typeof left) {
      send('stock-detail-chart-availability', { ...current, operation: 'GAP_FILL', operationId: gapId,
        gapId, reason: 'FILLING_GAP', ...range })
    }
    announce('active', { from: '2026-12-14T06:00:00Z', through: '2026-12-14T06:01:00Z' })
    announce('left', left)
    announce('right', right)
    detail.recordVisibleStart('2026-12-14T06:15:00Z', '2026-12-14T06:19:00Z', left)
    detail.recordVisibleStart('2026-12-14T06:15:00Z', '2026-12-14T06:19:00Z', right)

    send('stock-detail-history-complete', { ...current, gapId: 'active', snapshotId: 'active-page',
      chartRevision: 0, partCount: 0, barCount: 0, observedAt, gapResult: 'RESOLVED' })
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, 'right', 'gapId')
    expect(requestStockHistory).not.toHaveBeenCalledWith(expect.any(Object), 1, 'left', 'gapId')
  })

  it('같은 판과 시간 위치의 이전 HTTP 오류가 새 재시도를 종료하지 않는다', async () => {
    let rejectOld: (error: ApiError) => void = () => {}
    vi.mocked(requestStockHistory).mockImplementationOnce(() => new Promise((_, reject) => { rejectOld = reject }))
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    const beforeTime = '2026-12-14T06:28:56Z'
    send('stock-detail-sync', current)
    send('stock-detail-chart-part', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, partIndex: 0, bars: [at(beforeTime)] })
    send('stock-detail-chart-complete', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, barCount: 1, observedAt, nextBeforeTime: beforeTime })
    detail.loadEarlier()
    vi.advanceTimersByTime(12_001)
    detail.loadEarlier()

    rejectOld(new ApiError('STOCK_DETAIL_SELECTION_CONFLICT', 'old attempt', 409))
    await flushPromises()
    expect(detail.historyState).toBe('loading')
    expect(selectStockDetail).toHaveBeenCalledTimes(1)
  })

  it('접수 응답 전 도착한 조각 중 서버가 선택한 요청의 조각과 완료만 적용한다', async () => {
    let admit: (value: { selectionVersion: number; resultTraceId: string }) => void = () => {}
    vi.mocked(requestStockHistory).mockImplementationOnce(() => new Promise(resolve => { admit = resolve }))
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    const beforeTime = '2026-12-14T06:28:56Z'
    const nextBeforeTime = '2026-12-14T06:28:55Z'
    send('stock-detail-sync', current)
    send('stock-detail-chart-part', { ...current, snapshotId: 'head', chartRevision: 1, partCount: 1,
      partIndex: 0, bars: [at(beforeTime)] })
    send('stock-detail-chart-complete', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, barCount: 1, observedAt, nextBeforeTime: beforeTime })
    detail.loadEarlier()

    const page = { ...current, beforeTime, snapshotId: 'page', chartRevision: 0, partCount: 1 }
    send('stock-detail-history-part', { ...page, traceId: 'chart-accepted', partIndex: 0, bars: [at(nextBeforeTime)] })
    send('stock-detail-history-part', { ...page, traceId: 'chart-old', partIndex: 0,
      bars: [{ ...at(nextBeforeTime), close: 123 }] })
    send('stock-detail-history-error', { ...page, traceId: 'chart-old', reason: 'PAGE_INVALIDATED' })
    send('stock-detail-history-complete', { ...page, traceId: 'chart-accepted', observedAt, barCount: 1, nextBeforeTime })
    expect(detail.bars).toHaveLength(1)

    admit({ selectionVersion: 1, resultTraceId: 'chart-accepted' })
    await flushPromises()
    expect(detail.bars[0]).toMatchObject({ time: nextBeforeTime, close: bar.close })
    detail.loadEarlier()
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, nextBeforeTime, 'beforeTime')
  })

  it('시간형 최초 완료를 놓치면 같은 위치에서 재시도하고 완료 후 한 번만 전진한다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    send('stock-detail-sync', current)
    const beforeTime = '2026-12-14T06:28:56Z'
    const nextBeforeTime = '2026-12-14T06:28:55Z'
    send('stock-detail-chart-part', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, partIndex: 0, bars: [at(beforeTime)] })
    send('stock-detail-chart-complete', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, barCount: 1, observedAt, nextBeforeTime: beforeTime })
    detail.loadEarlier()
    vi.advanceTimersByTime(12_001)
    expect(detail.historyState).toBe('error')
    detail.loadEarlier()
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, beforeTime, 'beforeTime')

    const page = { ...current, beforeTime, snapshotId: 'replayed', chartRevision: 0, partCount: 1 }
    send('stock-detail-history-part', { ...page, partIndex: 0, bars: [at(nextBeforeTime)] })
    send('stock-detail-history-complete', { ...page, observedAt, barCount: 1, nextBeforeTime })
    send('stock-detail-history-complete', { ...page, observedAt, barCount: 1, nextBeforeTime })
    expect(detail.bars.map(candidate => candidate.time)).toEqual([nextBeforeTime, beforeTime])
    detail.loadEarlier()
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, nextBeforeTime, 'beforeTime')
  })

  it('처음 요청한 페이지가 무효화되면 기존 화면에서 수동 재시도를 제공한다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    const beforeTime = '2026-12-14T06:28:56Z'
    const head = { ...current, snapshotId: 'head', chartRevision: 1, partCount: 1 }
    send('stock-detail-sync', current)
    send('stock-detail-chart-part', { ...head, partIndex: 0, bars: [at(beforeTime)] })
    send('stock-detail-chart-complete', { ...head, barCount: 1, observedAt, nextBeforeTime: beforeTime })
    detail.loadEarlier()
    send('stock-detail-history-error', { ...current, beforeTime, reason: 'PAGE_INVALIDATED' })

    expect(selectStockDetail).toHaveBeenCalledTimes(1)
    expect(detail.historyState).toBe('error')
    expect(detail.bars.map(candidate => candidate.time)).toEqual([beforeTime])
  })

  it.each([false, true])('무효화된 과거 페이지 재동기화는 한 번만 시도한다 (복구 실패 %s)', failsAgain => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    const beforeTime = '2026-12-14T06:28:56Z'
    const older = '2026-12-14T06:28:55Z'
    const head = { snapshotId: 'head', chartRevision: 1, partCount: 1 }
    send('stock-detail-sync', current)
    send('stock-detail-chart-part', { ...current, ...head, partIndex: 0, bars: [at(beforeTime)] })
    send('stock-detail-chart-complete', { ...current, ...head, barCount: 1, observedAt, nextBeforeTime: beforeTime })
    reclaimVisitedPage(current, beforeTime, older)
    detail.loadEarlier()
    send('stock-detail-history-error', { ...current, beforeTime, reason: 'PAGE_INVALIDATED' })
    expect(selectStockDetail).toHaveBeenCalledTimes(2)
    expect(detail.bars.map(candidate => candidate.time)).toEqual([beforeTime])

    const next = { ...current, selectionVersion: 2 }
    send('stock-detail-sync', next)
    send('stock-detail-chart-part', { ...next, ...head, partIndex: 0, bars: [at(beforeTime)] })
    send('stock-detail-chart-complete', { ...next, ...head, barCount: 1, observedAt, nextBeforeTime: beforeTime })
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.objectContaining({ selectionVersion: 2 }), 1, beforeTime, 'beforeTime')
    if (failsAgain) {
      send('stock-detail-history-error', { ...next, beforeTime, reason: 'PAGE_INVALIDATED' })
    } else {
      const page = { ...next, snapshotId: 'older', chartRevision: 0, partCount: 1, beforeTime }
      send('stock-detail-history-part', { ...page, partIndex: 0, bars: [at(older)] })
      send('stock-detail-history-complete', { ...page, barCount: 1, observedAt, nextBeforeTime: older })
    }
    expect(detail.historyState).toBe(failsAgain ? 'error' : 'idle')
    expect(detail.bars.map(candidate => candidate.time)).toEqual(failsAgain ? [beforeTime] : [older, beforeTime])
    expect(selectStockDetail).toHaveBeenCalledTimes(2)
  })

  it('재동기화 중 최신으로 이동하면 새 판의 첫 화면을 받고 과거 목표를 더 요청하지 않는다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    const beforeTime = '2026-12-14T06:28:56Z'
    const older = '2026-12-14T06:28:55Z'
    const head = { snapshotId: 'head', chartRevision: 1, partCount: 1 }
    send('stock-detail-sync', current)
    send('stock-detail-chart-part', { ...current, ...head, partIndex: 0, bars: [at(beforeTime)] })
    send('stock-detail-chart-complete', { ...current, ...head, barCount: 1, observedAt, nextBeforeTime: beforeTime })
    reclaimVisitedPage(current, beforeTime, older)
    detail.loadEarlier()
    send('stock-detail-history-error', { ...current, beforeTime, reason: 'PAGE_INVALIDATED' })

    detail.releaseHistoryAwayFromLatest()
    expect(detail.bars.map(candidate => candidate.time)).toEqual([beforeTime])
    const next = { ...current, selectionVersion: 2 }
    send('stock-detail-sync', next)
    send('stock-detail-chart-part', { ...next, ...head, partIndex: 0, bars: [at(observedAt)] })
    send('stock-detail-chart-complete', { ...next, ...head, barCount: 1, observedAt, nextBeforeTime: observedAt })
    expect(detail.bars.map(candidate => candidate.time)).toEqual([observedAt])
    expect(requestStockHistory).not.toHaveBeenCalledWith(expect.objectContaining({ selectionVersion: 2 }),
      expect.anything(), expect.anything(), expect.anything())
  })

  function fillMonthlyHistory() {
    const market = { ...choice, interval: 'MONTH' as const }
    detail.setChoice(market)
    send('stock-detail-stream', { streamEpoch: 'revisit' })
    const identity = { ...payload('revisit'), ...market }
    const monthlyBar = (monthsAgo: number) => {
      const date = new Date(Date.UTC(2026, 11 - monthsAgo, 1)).toISOString().slice(0, 10)
      return { ...bar, startDate: date, endDate: date }
    }
    const head = { ...identity, snapshotId: 'head', chartRevision: 1, partCount: 1 }
    const firstCursor = monthlyBar(2).startDate
    send('stock-detail-sync', identity)
    send('stock-detail-chart-part', { ...head, partIndex: 0, bars: [monthlyBar(0)] })
    send('stock-detail-chart-complete', { ...head, barCount: 1, observedAt, nextBefore: firstCursor })

    function receivePage(index: number) {
      const skip = 2 + index * 192
      const metadata = { ...identity, snapshotId: 'page-' + index, chartRevision: 0, partCount: 1,
        before: monthlyBar(skip).startDate }
      detail.loadEarlier()
      send('stock-detail-history-part', { ...metadata, partIndex: 0,
        bars: Array.from({ length: 192 }, (_, offset) => monthlyBar(skip + 192 - offset)),
      })
      send('stock-detail-history-complete', { ...metadata, barCount: 192, observedAt,
        nextBefore: monthlyBar(skip + 192).startDate,
      })
    }

    for (let index = 0; index < 5; index++) receivePage(index)
    return { receivePage, monthlyBar, firstCursor }
  }

  it('최근 사용한 두 페이지를 지키고 회수된 중간 페이지를 재확보한 뒤에만 이전 구간을 연결한다', () => {
    const { receivePage, monthlyBar } = fillMonthlyHistory()
    for (const offset of [410, 620, 810]) {
      detail.recordVisibleStart(monthlyBar(offset).startDate, monthlyBar(offset - 10).startDate)
    }
    detail.recordVisibleStart(monthlyBar(220).startDate, monthlyBar(210).startDate)
    detail.recordVisibleStart(monthlyBar(120).startDate, monthlyBar(110).startDate)
    detail.recordVisibleStart(monthlyBar(0).startDate)
    receivePage(5)
    expect(detail.historyBudgetExceeded).toBe(false)
    expect(detail.bars).toHaveLength(385)
    expect(detail.bars[0]?.startDate).toBe(monthlyBar(386).startDate)
    receivePage(2)
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, monthlyBar(386).startDate)
    expect(detail.bars).toHaveLength(961)
    expect(new Set(detail.bars.map(row => row.startDate)).size).toBe(961)
  })

  it.each([false, true])('보유 한도에서 안 보이는 봉을 해제하고 같은 위치부터 재확보한다 (과거 화면 유지 %s)', keepHistoryVisible => {
    const { receivePage, monthlyBar, firstCursor } = fillMonthlyHistory()
    receivePage(5)
    expect(detail.historyBudgetExceeded).toBe(true)
    expect(detail.bars).toHaveLength(961)
    if (keepHistoryVisible) {
      detail.recordVisibleStart(monthlyBar(120).startDate, monthlyBar(110).startDate)
    } else {
      detail.releaseHistoryAwayFromLatest()
    }
    expect(detail.historyBudgetExceeded).toBe(false)
    expect(detail.bars).toHaveLength(keepHistoryVisible ? 193 : 1)

    detail.loadEarlier()
    const expectedCursor = keepHistoryVisible ? monthlyBar(194).startDate : firstCursor
    expect(requestStockHistory).toHaveBeenLastCalledWith(expect.any(Object), 1, expectedCursor)
  })

  it('재동기화 중에도 현재 이력 경계와 유효 시각을 화면에 적용한다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const first = { ...payload('epoch-sec'), ...seconds }
    const oldest = '2026-12-14T06:28:55Z'
    const newest = '2026-12-14T06:28:56Z'
    const head = { snapshotId: 'head', chartRevision: 1, partCount: 1 }
    send('stock-detail-sync', first)
    send('stock-detail-chart-part', { ...first, ...head, partIndex: 0, bars: [at(oldest), at(newest)] })
    send('stock-detail-chart-complete', { ...first, ...head, barCount: 2, observedAt, nextBeforeTime: oldest })
    reclaimVisitedPage(first, oldest, '2026-12-14T06:28:54Z')
    detail.recordVisibleStart(oldest)
    detail.loadEarlier()
    send('stock-detail-history-error', { ...first, beforeTime: oldest, reason: 'PAGE_INVALIDATED' })

    const next = { ...first, selectionVersion: 2 }
    send('stock-detail-sync', next)
    send('stock-detail-chart-window', { ...next, retentionFrom: oldest, serverNow: observedAt,
      validUntil: '2026-12-14T06:29:02Z',
      retentionSchedule: [{ effectiveAt: '2026-12-14T06:29:01Z', retentionFrom: newest }],
    })
    expect(detail.bars.map(bar => bar.time)).toEqual([oldest, newest])
    vi.advanceTimersByTime(1000)
    expect(detail.bars.map(bar => bar.time)).toEqual([newest])
    expect(detail.historyRetentionMoved).toBe(true)
    vi.advanceTimersByTime(1000)
    expect(detail.bars).toEqual([])
    expect(selectStockDetail).toHaveBeenCalledTimes(2)
  })

  it('만료로 인한 빈 완료가 1초봉 과거 요청을 종료한다', () => {
    detail.setChoice(seconds)
    send('stock-detail-stream', { streamEpoch: 'epoch-sec' })
    const current = { ...payload('epoch-sec'), ...seconds }
    send('stock-detail-sync', current)
    const beforeTime = '2026-12-14T06:28:56Z'
    send('stock-detail-chart-part', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, partIndex: 0, bars: [at(beforeTime)] })
    send('stock-detail-chart-complete', { ...current, snapshotId: 'head', chartRevision: 1,
      partCount: 1, barCount: 1, observedAt, nextBeforeTime: beforeTime })
    detail.loadEarlier()
    expect(detail.historyState).toBe('loading')
    send('stock-detail-history-complete', { ...current, beforeTime, endReason: 'RETENTION_BOUNDARY',
      snapshotId: 'empty', chartRevision: 0, partCount: 0, barCount: 0, observedAt })
    expect(detail.historyBoundaryReached).toBe(true)
    expect(detail.historyBoundaryUnverified).toBe(false)
    expect(detail.historyState).toBe('end')
  })
})


describe('종목별 실시간 구독 상태', () => {
  it('현재 선택의 sync로만 정상 표시하고 복구 포기는 다음 확인까지 유지한다', async () => {
    send('stock-detail-stream', { streamEpoch: 'first' })
    initialQuote('first')
    send('realtime-status', { status: 'READY' })
    expect(detail.subscriptionState).toBe('CHECKING')
    send('stock-detail-sync', payload('first'))
    expect(detail.subscriptionState).toBe('CONNECTED')
    send('realtime-status', { status: 'RECOVERING' })
    send('stock-detail-sync', { ...payload('first'), syncVersion: 2 })
    expect(detail.subscriptionState).toBe('RECONNECTING')
    send('realtime-status', { status: 'READY' })
    expect(detail.subscriptionState).toBe('RECONNECTING')
    send('stock-detail-sync', { ...payload('first'), syncVersion: 3 })
    expect(detail.subscriptionState).toBe('CONNECTED')
    send('realtime-status', { status: 'UNAVAILABLE' })
    expect(detail.subscriptionState).toBe('UNAVAILABLE')
    disconnect()
    await vi.advanceTimersByTimeAsync(2000)
    send('stock-detail-stream', { streamEpoch: 'second' })
    expect(detail.subscriptionState).toBe('UNAVAILABLE')
    send('stock-detail-sync', { ...payload('first'), syncVersion: 4 })
    expect(detail.subscriptionState).toBe('UNAVAILABLE')
    send('stock-detail-sync', payload('second'))
    expect(detail.subscriptionState).toBe('CONNECTED')
  })
})
