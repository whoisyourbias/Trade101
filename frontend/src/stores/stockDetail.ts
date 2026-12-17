import { defineStore } from 'pinia'
import { computed, ref, shallowRef, watch } from 'vue'
import type { EventSourceMessage } from 'eventsource-parser'
import { ApiError } from '@/api/errors'
import { releaseStockDetail, requestStockHistory, retryStockCorrection, selectStockDetail } from '@/api/stockDetail'
import type { AreaState, Bar, DetailEnvelope, HistoryPurpose, Quote, Selection, Snapshot, StockChoice } from '@/types/stockDetail'
import { koreanToday, subtractMonths } from '@/utils/stockChartDates'
import { indicatorWarmup } from '@/utils/chartIndicators'
import { useMemberSseStore } from './memberSse'
import { chartHistoryFits } from './chartHistoryBudget'

type HistoryLocation = { before?: string; beforeTime?: string; gapId?: string }
type Part = Snapshot & HistoryLocation & { partIndex: number; bars: Bar[]; gapBefore?: string }
type Availability = { operation: 'GAP_FILL' | 'CORRECTION'; operationId: string; gapId?: string; from: string; through: string; reason: string }
type ChartWindow = { retentionFrom: string; serverNow: string; validUntil: string; retentionSchedule: { effectiveAt: string; retentionFrom: string }[] }
type Complete = Snapshot & HistoryLocation & { barCount: number; observedAt: string; nextBefore?: string; nextBeforeTime?: string; endReason?: string; gapResult?: string; partial?: boolean; gapBefore?: string; gapNextBefore?: string }
type HistoryError = HistoryLocation & { gapBefore?: string; reason?: string }
type HistoryFrame = { traceId?: string } & (
  | { kind: 'part'; data: Part }
  | { kind: 'complete'; data: Complete }
  | { kind: 'error'; data: HistoryError }
)
type HistoryAttempt = {
  resultTraceId?: string | null
  frames: HistoryFrame[]
  bufferedRowCount: number
  budgetBlockedTraces: Set<string>
}

function barKey(bar: Bar) { return bar.time ?? bar.startDate }

function mergeBars(older: readonly Bar[], newer: readonly Bar[]) {
  const merged: Bar[] = []
  let left = 0
  let right = 0
  while (left < older.length && right < newer.length) {
    const previous = older[left]!
    const incoming = newer[right]!
    const previousKey = barKey(previous)
    const incomingKey = barKey(incoming)
    if (previousKey < incomingKey) {
      merged.push(previous)
      left++
    } else {
      merged.push(incoming)
      right++
      if (previousKey === incomingKey) left++
    }
  }
  while (left < older.length) merged.push(older[left++]!)
  while (right < newer.length) merged.push(newer[right++]!)
  return merged
}

type Upsert = { fromRevision: number; chartRevision: number; bar: Bar; observedAt: string }
type Patch = Omit<Upsert, 'bar'> & { bars: Bar[]; firstKey: string }

export const useStockDetailStore = defineStore('stockDetail', () => {
  const stream = useMemberSseStore()
  const quote = ref<Quote>()
  // 이력 병합과 실시간 갱신은 배열을 교체하므로 보유한 봉마다 반응성을 추적할 필요가 없다.
  const recentBars = shallowRef<readonly Bar[]>([])
  const olderBars = shallowRef<readonly Bar[]>([])
  const missingPages = new Map<string, 'before' | 'beforeTime'>()
  const pageUsage = new Map<string, { from: string; used: number }>()
  let usageSequence = 0
  const continuousFrom = ref<string>()
  const recovery = shallowRef<{ target?: string; previous: Bar[] }>()
  const bars = computed(() => {
    if (recovery.value) return recovery.value.previous
    // Keep older cached pages behind a reclaimed page out of the time axis
    // until the original page has been verified and restored.
    const boundary = continuousFrom.value
    const connected = boundary ? olderBars.value.filter(row => barKey(row) >= boundary) : olderBars.value
    if (choice.value?.interval === 'SECOND') {
      return mergeBars(connected, recentBars.value)
    }
    const first = recentBars.value[0] ? barKey(recentBars.value[0]) : undefined
    return [...connected.filter(bar => !first || barKey(bar) < first), ...recentBars.value]
  })
  const historyBefore = ref<string>()
  let historyTimeBased = false
  // 지표가 표시 첫 봉부터 값을 내도록 표시 이력 앞쪽 봉을 따로 보관한다. 화면에는 그리지 않는다.
  const contextBars = shallowRef<readonly Bar[]>([])
  let contextBefore: string | undefined
  let contextTimeBased = false
  let contextEndReason: string | undefined
  let contextState: 'idle' | 'failed' | 'exhausted' = 'idle'
  const contextPages: { before: string; key: 'before' | 'beforeTime'; from: string }[] = []
  let earlierAfterContext = false
  let contextPromoted = false
  let pendingPurpose: HistoryPurpose = 'DISPLAY'
  const publishedHistoryLocations = new Map<string, 'before' | 'beforeTime'>()
  let revisitLocation: { before: string; key: 'before' | 'beforeTime' } | undefined
  let pendingRevisit = false
  let earlierAfterGap = false
  const historyState = ref<'idle' | 'loading' | 'error' | 'end'>('idle')
  const historyParts = new Map<number, Part>()
  const historyBudgetExceeded = ref(false)
  const historyEndReason = ref<string>()
  const historyBoundaryUnverified = computed(() => historyEndReason.value === 'CALENDAR_UNVERIFIED')
  const historyBoundaryReached = computed(() => historyEndReason.value === 'RETENTION_BOUNDARY')
  const historyRetentionMoved = ref(false)
  let visibleStart: string | undefined
  let visibleThrough: string | undefined
  let viewportTarget: { from: string; through: string } | undefined
  const fitRevision = ref(0)
  let fillingRange = false
  let pendingAttempt: HistoryAttempt | undefined
  let pendingBefore: string | undefined
  let pendingGapBefore: string | undefined
  const gapPositions = new Map<string, string>()
  let pendingKey: keyof HistoryLocation = 'before'
  let windowTimer: ReturnType<typeof setTimeout> | undefined
  let currentWindow: ChartWindow | undefined
  let windowReceivedAt = 0
  let retentionFrom = Number.NEGATIVE_INFINITY
  const availability = ref<Record<string, Availability>>({})
  const correctionPending = computed(() => Object.values(availability.value).some(state => state.operation === 'CORRECTION'))
  const correctionFailed = computed(() => Object.values(availability.value).some(state => state.reason === 'CORRECTION_FAILED'))
  const unverifiedRanges = computed(() => Object.values(availability.value)
    .filter(state => state.operation === 'GAP_FILL')
    .map(({ from, through }) => ({ from, through })))
  const blockedBySourceGap = ref(false)
  const sourceGap = computed(() => blockedBySourceGap.value
    || Object.values(availability.value).some(state => state.reason === 'SOURCE_GAP'))
  let failedGap: string | undefined
  let pendingTimer: ReturnType<typeof setTimeout> | undefined

  function setWindow(next: ChartWindow) {
    currentWindow = next
    windowReceivedAt = performance.now()
    updateWindow()
  }

  function updateWindow() {
    clearTimeout(windowTimer)
    const current = currentWindow
    if (!current) return
    const now = Date.parse(current.serverNow) + performance.now() - windowReceivedAt
    const validUntil = Date.parse(current.validUntil)
    if (now >= validUntil) {
      retentionFrom = Number.POSITIVE_INFINITY
      chartState.value = 'INTERRUPTED'
    } else {
      let from = current.retentionFrom
      for (const change of current.retentionSchedule) {
        if (Date.parse(change.effectiveAt) <= now) from = change.retentionFrom
      }
      retentionFrom = Date.parse(from)
      const future = current.retentionSchedule.find(change => Date.parse(change.effectiveAt) > now)
      windowTimer = setTimeout(updateWindow, Math.min(2_147_483_647,
        Math.max(1, (future ? Date.parse(future.effectiveAt) : validUntil) - now)))
    }
    if (visibleStart && Date.parse(visibleStart) < retentionFrom && bars.value.some(retained)) {
      historyRetentionMoved.value = true
    }
    recentBars.value = recentBars.value.filter(retained)
    olderBars.value = olderBars.value.filter(retained)
    contextBars.value = contextBars.value.filter(retained)
    if (missingPages.size) {
      for (const [before, type] of missingPages) {
        if (type === 'beforeTime' && Date.parse(before) <= retentionFrom) missingPages.delete(before)
      }
      selectRevisit()
    }
    const recovering = recovery.value
    if (recovering) {
      recovery.value = { ...recovering, previous: recovering.previous.filter(retained) }
    }
  }

  function retained(bar: Bar) {
    return !bar.time || Date.parse(bar.time) >= retentionFrom
  }

  function clearWindow() {
    currentWindow = undefined
    visibleStart = undefined
    visibleThrough = undefined
    viewportTarget = undefined
    historyRetentionMoved.value = false
    retentionFrom = Number.NEGATIVE_INFINITY
    clearTimeout(windowTimer)
  }

  function updateAvailability(state: Availability) {
    const key = JSON.stringify([state.operation, state.operationId, state.from, state.through])
    if (state.reason === 'READY' || state.reason === 'OUTSIDE_RETENTION') {
      delete availability.value[key]
    } else {
      availability.value[key] = state
      if (state.reason === 'FILLING_GAP' && state.gapId) startWaitingGap()
    }
  }

  function canHoldHistory(rows: Bar[], replacePart?: number, buffered: readonly HistoryFrame[] = []) {
    const interval = choice.value?.interval
    if (!interval) return false
    const inFlight = [...historyParts.entries()].flatMap(([index, part]) => index === replacePart ? [] : [part.bars])
    const waiting = buffered.flatMap(frame => frame.kind === 'part' ? [frame.data.bars] : [])
    return chartHistoryFits(interval,
      [recentBars.value, olderBars.value, recovery.value?.previous ?? [], contextBars.value, ...inFlight, ...waiting], rows)
  }

  function mergeOlder(data: Bar[]) {
    const unique = new Map<string, Bar>()
    for (const bar of data) {
      if (retained(bar)) unique.set(barKey(bar), bar)
    }
    if (unique.size === 0) return true
    const sorted = [...unique.values()].sort((a, b) => barKey(a).localeCompare(barKey(b)))
    const interval = choice.value?.interval
    if (!interval || !chartHistoryFits(interval,
      [recentBars.value, olderBars.value, recovery.value?.previous ?? [], contextBars.value], sorted)) {
      historyBudgetExceeded.value = true
      return false
    }
    olderBars.value = mergeBars(olderBars.value, sorted)
    return true
  }

  function keepVisitedTail(replacement: Bar[]) {
    if ((!historyTimeBased && choice.value?.interval !== 'SECOND') || !olderBars.value.length || !replacement.length) return
    const first = barKey(replacement[0]!)
    mergeOlder(recentBars.value.filter(bar => bar.status === 'FINAL' && barKey(bar) < first))
  }

  function resetHistory() {
    fillingRange = false
    clearTimeout(pendingTimer)
    historyBefore.value = undefined
    historyTimeBased = false
    const boundary = continuousFrom.value
    if (boundary) olderBars.value = olderBars.value.filter(row => barKey(row) >= boundary)
    continuousFrom.value = undefined
    missingPages.clear()
    pageUsage.clear()
    usageSequence = 0
    publishedHistoryLocations.clear()
    revisitLocation = undefined
    pendingRevisit = false
    earlierAfterGap = false
    historyState.value = 'idle'
    historyBudgetExceeded.value = false
    historyEndReason.value = undefined
    blockedBySourceGap.value = false
    failedGap = undefined
    pendingAttempt = undefined
    pendingBefore = undefined
    pendingGapBefore = undefined
    gapPositions.clear()
    historyParts.clear()
    clearContext()
    contextState = 'idle'
    earlierAfterContext = false
    contextPromoted = false
    pendingPurpose = 'DISPLAY'
  }

  function clearContext() {
    contextBars.value = []
    contextBefore = undefined
    contextTimeBased = false
    contextEndReason = undefined
    contextPages.length = 0
  }
  const chartObservedAt = ref<string>()
  const quoteState = ref<AreaState>('LOADING')
  const subscriptionState = ref<'CHECKING' | 'CONNECTED' | 'RECONNECTING' | 'UNAVAILABLE'>('CHECKING')
  const chartState = ref<AreaState>('LOADING')
  const choice = ref<StockChoice>()
  let active: Selection | undefined
  let sequence = 0
  let version = 0
  let chartRevision = 0
  let replacingChart = false
  let parts = new Map<number, Part>()
  let stopListening: (() => void) | undefined
  let readyTimer: ReturnType<typeof setTimeout> | undefined
  let upstreamRecovering = false

  function clear() {
    subscriptionState.value = 'CHECKING'
    recovery.value = undefined
    quote.value = undefined
    clearWindow()
    availability.value = {}
    recentBars.value = []
    olderBars.value = []
    resetHistory()
    chartObservedAt.value = undefined
    quoteState.value = 'LOADING'
    chartState.value = 'LOADING'
  }

  function setChoice(next: StockChoice) {
    if (choice.value?.stockCode === next.stockCode && choice.value.interval === next.interval
        && choice.value.rangeMonths === next.rangeMonths && choice.value.startDate === next.startDate
        && choice.value.endDate === next.endDate) return
    recovery.value = undefined
    if (choice.value?.stockCode === next.stockCode && quoteState.value !== 'ACCESS_LOST') {
      clearWindow()
      availability.value = {}
      recentBars.value = []
      olderBars.value = []
      resetHistory()
      chartObservedAt.value = undefined
      chartState.value = 'LOADING'
    } else {
      clear()
    }
    if (subscriptionState.value !== 'UNAVAILABLE') subscriptionState.value = 'CHECKING'
    choice.value = next
    if (!stopListening) stopListening = stream.listen(receive)
    if (stream.epoch) register(stream.epoch)
  }

  function register(epoch: string) {
    if (!choice.value) return
    clearTimeout(readyTimer)
    version = 0
    parts.clear()
    active = { ...choice.value, streamEpoch: epoch, selectionVersion: ++sequence }
    submit(active, Date.now() + 10_000)
  }

  function submit(request: Selection, deadline: number) {
    void selectStockDetail(request).catch((error: unknown) => {
      if (active !== request || version !== 0 || upstreamRecovering) return
      if (error instanceof ApiError) {
        if (error.code === 'REALTIME_SUBSCRIPTION_NOT_READY' && Date.now() < deadline) {
          readyTimer = setTimeout(() => submit(request, deadline), 500)
          return
        }
        if (error.code === 'STOCK_DETAIL_STREAM_STALE') {
          stream.recover()
          return
        }
        if (error.status === 401 || error.code === 'KIWOOM_CONNECTION_REQUIRED') {
          accessLost()
          return
        }
      }
      subscriptionState.value = 'UNAVAILABLE'
      quoteState.value = 'TEMPORARY_FAILURE'
      chartState.value = 'TEMPORARY_FAILURE'
    })
  }

  function accessLost() {
    clear()
    clearTimeout(readyTimer)
    active = undefined
    version = 0
    parts.clear()
    quoteState.value = 'ACCESS_LOST'
    chartState.value = 'ACCESS_LOST'
    stopListening?.()
    stopListening = undefined
  }

  function interrupt() {
    if (subscriptionState.value !== 'UNAVAILABLE') subscriptionState.value = 'RECONNECTING'
    quoteState.value = 'INTERRUPTED'
    chartState.value = 'INTERRUPTED'
    parts.clear()
    resetHistory()
  }

  function retry() {
    if (stream.epoch) register(stream.epoch)
    else stream.reconnect()
  }

  function stop() {
    const previous = active
    active = undefined
    choice.value = undefined
    clearTimeout(readyTimer)
    parts.clear()
    if (previous) void releaseStockDetail(previous).catch(() => undefined)
    stopListening?.()
    stopListening = undefined
    upstreamRecovering = false
    clear()
  }

  watch(() => stream.epoch, (epoch) => {
    if (epoch && choice.value) {
      sequence = 0
      upstreamRecovering = false
      register(epoch)
    }
  }, { flush: 'sync' })

  watch(() => stream.status, (status) => {
    if (!choice.value) return
    if (status === 'denied') accessLost()
    else if (status === 'interrupted' || status === 'occupied') {
      clearTimeout(readyTimer)
      active = undefined
      interrupt()
      if (status === 'occupied') subscriptionState.value = 'UNAVAILABLE'
    }
  }, { flush: 'sync' })

  function receive(message: EventSourceMessage) {
    if (message.event === 'realtime-status') {
      const { status } = JSON.parse(message.data) as { status: string }
      if (status === 'RECOVERING') {
        upstreamRecovering = true
        clearTimeout(readyTimer)
        interrupt()
      } else if (status === 'UNAVAILABLE') {
        upstreamRecovering = true
        clearTimeout(readyTimer)
        interrupt()
        subscriptionState.value = 'UNAVAILABLE'
      } else if (status === 'READY' && upstreamRecovering) {
        upstreamRecovering = false
        if (active && version === 0) register(active.streamEpoch)
      }
      return
    }
    if (!active || !message.event?.startsWith('stock-detail-') || message.event === 'stock-detail-stream') return
    const payload = JSON.parse(message.data) as DetailEnvelope
    if (payload.streamEpoch !== active.streamEpoch || payload.selectionVersion !== active.selectionVersion
        || payload.stockCode !== active.stockCode || payload.interval !== active.interval
        || payload.rangeMonths !== active.rangeMonths || payload.startDate !== active.startDate
        || payload.endDate !== active.endDate) return
    if (message.event === 'stock-detail-sync') {
      if (upstreamRecovering || payload.syncVersion <= version) return
      version = payload.syncVersion
      subscriptionState.value = 'CONNECTED'
      parts.clear()
      chartRevision = 0
      replacingChart = true
      availability.value = {}
      resetHistory()
      return
    }
    if (upstreamRecovering || payload.syncVersion !== version || version === 0) return
    switch (message.event) {
      case 'stock-detail-quote':
        quote.value = payload as DetailEnvelope & Quote
        quoteState.value = 'READY'
        break
      case 'stock-detail-chart-part': {
        const part = payload as DetailEnvelope & Part
        if (part.partCount < 1 || part.partCount > 192 || part.partIndex < 0 || part.partIndex >= part.partCount) {
          retry()
          return
        }
        parts.set(part.partIndex, part)
        break
      }
      case 'stock-detail-chart-window':
        setWindow(payload as DetailEnvelope & ChartWindow)
        break
      case 'stock-detail-chart-availability':
        updateAvailability(payload as DetailEnvelope & Availability)
        break
      case 'stock-detail-history-part':
        handleHistoryFrame({ kind: 'part', data: payload as DetailEnvelope & Part,
          traceId: payload.traceId })
        break
      case 'stock-detail-history-complete':
        handleHistoryFrame({ kind: 'complete', data: payload as DetailEnvelope & Complete,
          traceId: payload.traceId })
        break
      case 'stock-detail-history-error':
        handleHistoryFrame({ kind: 'error', data: payload as DetailEnvelope & HistoryError,
          traceId: payload.traceId })
        break
      case 'stock-detail-chart-complete':
        completeChart(payload as DetailEnvelope & Complete)
        break
      case 'stock-detail-chart-patch':
        applyPatch(payload as DetailEnvelope & Patch)
        break
      case 'stock-detail-chart-upsert':
        applyBar(payload as DetailEnvelope & Upsert)
        break
      case 'stock-detail-state': {
        const { state, area } = payload as DetailEnvelope & { state: AreaState; area: 'QUOTE' | 'CHART' | 'BOTH' }
        if (state === 'ACCESS_LOST') accessLost()
        else {
          if (area !== 'CHART') {
            if (state === 'EMPTY' || state === 'NOT_FOUND') quote.value = undefined
            quoteState.value = state
          }
          if (area !== 'QUOTE') {
            if (state === 'EMPTY' || state === 'NOT_FOUND') {
              recentBars.value = []
              olderBars.value = []
              resetHistory()
              chartObservedAt.value = undefined
            }
            chartState.value = state
          }
        }
      }
    }
  }

  function retryCorrection() {
    const request = active
    if (!request || !correctionFailed.value) return
    const requestVersion = version
    void retryStockCorrection(request, requestVersion).catch((error: unknown) => {
      if (request === active && requestVersion === version && error instanceof ApiError && error.status === 401) {
        accessLost()
      }
    })
  }

  function recordVisibleStart(time: string | undefined, through = time,
    target?: { from: string; through: string }) {
    viewportTarget = target
    visibleStart = time
    visibleThrough = through
    if (time && through) {
      usageSequence++
      for (const [before, page] of pageUsage) {
        if (before > time && page.from <= through && !missingPages.has(before)) page.used = usageSequence
      }
      reclaimUnseenHistory(time)
    }
    if (time && !replacingChart && !recovery.value && historyState.value !== 'error') startWaitingGap()
  }

  function startWaitingGap(exclude?: string) {
    if (pendingBefore) return
    const candidates = Object.values(availability.value).filter(state =>
      state.reason === 'FILLING_GAP' && state.gapId && state.gapId !== exclude && state.gapId !== failedGap)
    const from = visibleStart
    const through = visibleThrough
    const visible = from && through
      ? candidates.find(state => state.from <= through && state.through > from)
      : undefined
    const target = viewportTarget
    const upcoming = target
      ? candidates.find(state => state.from <= target.through && state.through > target.from)
      : undefined
    const next = (visible ?? upcoming ?? (from ? undefined : candidates[0]))?.gapId
    if (next) requestHistory(next, 'gapId')
  }

  function cancelEarlierDemand() {
    earlierAfterGap = false
  }

  function releaseHistoryAwayFromLatest() {
    cancelEarlierDemand()
    viewportTarget = undefined
    historyRetentionMoved.value = false
    if (recovery.value) {
      recovery.value = version > 0 && !replacingChart ? undefined : { previous: recovery.value.previous }
    }
    const latest = recentBars.value[recentBars.value.length - 1]
    if (latest) reclaimUnseenHistory(visibleStart ?? barKey(latest))
  }

  function reclaimUnseenHistory(protectedFrom: string) {
    if (!historyBudgetExceeded.value || pendingBefore || recovery.value) return
    const oldest = olderBars.value[0]
    const latestStart = recentBars.value[0]
    if (!oldest || !latestStart) return
    let victim: string | undefined
    let leastUsed = Infinity
    for (const [before, page] of pageUsage) {
      if (missingPages.has(before) || before > protectedFrom || before > barKey(latestStart)
        || before <= barKey(oldest) || page.from >= before) continue
      if (page.used < leastUsed || (page.used === leastUsed && (!victim || before > victim))) {
        victim = before
        leastUsed = page.used
      }
    }
    if (!victim) return
    const from = pageUsage.get(victim)!.from
    const before = victim
    const retained = olderBars.value.filter(row => barKey(row) < from || barKey(row) >= before)
    if (retained.length === olderBars.value.length) return
    missingPages.set(before, publishedHistoryLocations.get(before)!)
    selectRevisit()
    olderBars.value = retained
    historyBudgetExceeded.value = false
    historyState.value = 'idle'
  }

  function selectRevisit() {
    const before = [...missingPages.keys()].sort().pop()
    continuousFrom.value = before
    revisitLocation = before ? { before, key: missingPages.get(before)! } : undefined
  }

  function loadEarlier() {
    if (pendingBefore) {
      if (pendingPurpose === 'CONTEXT') {
        earlierAfterContext = true
        historyState.value = 'loading'
      } else if (pendingKey === 'gapId' && (historyBefore.value || revisitLocation)) earlierAfterGap = true
      return
    }
    if (!revisitLocation && !failedGap && promoteContext()) return
    if (revisitLocation) {
      requestHistory(revisitLocation.before, revisitLocation.key, true)
    } else if (failedGap) {
      requestHistory(failedGap, 'gapId')
    } else if (historyBefore.value) {
      requestHistory(historyBefore.value, historyTimeBased ? 'beforeTime' : 'before')
    }
  }

  function requestHistory(before: string, key: keyof HistoryLocation, revisit = false, purpose: HistoryPurpose = 'DISPLAY') {
    const request = active
    if (!request || pendingBefore || version === 0 || upstreamRecovering) return
    const requestVersion = version
    const attempt: HistoryAttempt = { frames: [], bufferedRowCount: 0, budgetBlockedTraces: new Set() }
    pendingAttempt = attempt
    pendingBefore = before
    pendingKey = key
    pendingRevisit = revisit
    pendingPurpose = purpose
    const gapBefore = key === 'gapId' ? gapPositions.get(before) : undefined
    pendingGapBefore = gapBefore
    if (purpose === 'DISPLAY') historyState.value = 'loading'
    pendingTimer = setTimeout(() => {
      if (pendingAttempt === attempt && request === active && requestVersion === version) failHistory()
    }, 12_000)
    const result = purpose === 'CONTEXT' ? requestStockHistory(request, requestVersion, before, key, undefined, purpose)
      : key === 'before' ? requestStockHistory(request, requestVersion, before)
        : gapBefore ? requestStockHistory(request, requestVersion, before, key, gapBefore)
          : requestStockHistory(request, requestVersion, before, key)
    void result.then(({ resultTraceId }) => {
      if (pendingAttempt !== attempt || request !== active || requestVersion !== version) return
      attempt.resultTraceId = resultTraceId ?? null
      if (resultTraceId && attempt.budgetBlockedTraces.has(resultTraceId)) {
        if (pendingPurpose === 'DISPLAY') historyBudgetExceeded.value = true
        failHistory()
        return
      }
      const frames = attempt.frames
      attempt.frames = []
      attempt.bufferedRowCount = 0
      for (const frame of frames) {
        if (pendingAttempt !== attempt) break
        handleHistoryFrame(frame)
      }
    }).catch((error: unknown) => {
      if (pendingAttempt !== attempt || request !== active || requestVersion !== version) return
      if (error instanceof ApiError && (error.status === 401 || error.code === 'KIWOOM_CONNECTION_REQUIRED')) {
        accessLost()
      } else if (!(error instanceof ApiError && error.status === 409 && recoverHistory())) {
        failHistory()
      }
    })
  }

  function recoverHistory() {
    const target = pendingBefore
    if (!target || !pendingRevisit || recovery.value || !stream.epoch) return false
    recovery.value = { target, previous: bars.value }
    resetHistory()
    historyState.value = 'loading'
    register(stream.epoch)
    return true
  }

  function resumeHistoryRecovery() {
    const recovering = recovery.value
    if (!recovering) return false
    const next = historyBefore.value
    if (recovering.target && next && next >= recovering.target
      && (!historyTimeBased || Date.parse(next) > retentionFrom)) {
      requestHistory(next, historyTimeBased ? 'beforeTime' : 'before')
      return true
    }
    recovery.value = undefined
    return false
  }

  function failHistory() {
    clearTimeout(pendingTimer)
    if (pendingPurpose === 'CONTEXT') {
      // 계산용 봉을 받지 못해도 표시 이력 상태는 바꾸지 않고 이미 받은 봉으로만 계산한다.
      contextState = 'failed'
      finishPending()
      continueAfterContext()
      return
    }
    if (pendingKey === 'gapId') failedGap = pendingBefore
    pendingRevisit = false
    pendingAttempt = undefined
    pendingBefore = undefined
    pendingGapBefore = undefined
    historyParts.clear()
    historyState.value = 'error'
    if (visibleStart) reclaimUnseenHistory(visibleStart)
  }

  function matchesHistory(location: HistoryLocation & { gapBefore?: string }) {
    return pendingBefore !== undefined && location[pendingKey] === pendingBefore && location.gapBefore === pendingGapBefore
  }

  function handleHistoryFrame(frame: HistoryFrame) {
    const attempt = pendingAttempt
    if (!attempt) return
    const { data } = frame
    const legacyDatePart = frame.kind === 'part' && pendingKey === 'before' && !data.before
      && data.gapBefore === pendingGapBefore
    if (!matchesHistory(data) && !legacyDatePart) return
    if (frame.traceId && attempt.resultTraceId === undefined) {
      // The SSE stream can deliver data before the HTTP response identifies the accepted request.
      const rows = frame.kind === 'part' ? frame.data.bars : []
      if (attempt.frames.length >= 386 || attempt.bufferedRowCount + rows.length > 384) return
      if (!canHoldHistory(rows, undefined, attempt.frames)) {
        if (attempt.budgetBlockedTraces.size < 4) attempt.budgetBlockedTraces.add(frame.traceId)
        return
      }
      attempt.frames.push(frame)
      attempt.bufferedRowCount += rows.length
      return
    }
    if (attempt.resultTraceId && frame.traceId !== attempt.resultTraceId) return
    if (frame.kind === 'part') {
      const part = frame.data
      if (part.partCount < 1 || part.partCount > 192 || part.partIndex < 0 || part.partIndex >= part.partCount) return
      if (!canHoldHistory(part.bars, part.partIndex)) {
        if (pendingPurpose === 'DISPLAY') historyBudgetExceeded.value = true
        failHistory()
        return
      }
      historyParts.set(part.partIndex, part)
    } else if (frame.kind === 'complete') {
      completeHistory(frame.data)
    } else if (pendingPurpose === 'CONTEXT') {
      failHistory()
    } else if (!(frame.data.reason === 'PAGE_INVALIDATED' && recoverHistory())) {
      blockedBySourceGap.value = frame.data.reason === 'SOURCE_GAP'
      failHistory()
    }
  }

  function completeHistory(complete: Complete) {
    if (!matchesHistory(complete)) return
    const data = assemble(complete, historyParts)
    if (!data) {
      failHistory()
      return
    }
    if (pendingPurpose === 'CONTEXT') {
      completeContext(complete, data)
      return
    }
    if (!mergeOlder(data)) {
      failHistory()
      return
    }
    historyBudgetExceeded.value = false
    if (complete.partial) {
      historyParts.clear()
      return
    }
    if (pendingRevisit) {
      if (pendingBefore) {
        missingPages.delete(pendingBefore)
        const page = pageUsage.get(pendingBefore)
        if (page) page.used = ++usageSequence
      }
      selectRevisit()
      pendingRevisit = false
    } else if (pendingBefore && pendingKey !== 'gapId') {
      publishedHistoryLocations.set(pendingBefore, pendingKey)
      const from = complete.nextBeforeTime ?? complete.nextBefore ??
        data.reduce((first, row) => barKey(row) < first ? barKey(row) : first, pendingBefore)
      if (from && data.length) pageUsage.set(pendingBefore, { from, used: 0 })
      if (publishedHistoryLocations.size > 256) {
        const oldestLocation = publishedHistoryLocations.keys().next().value
        if (oldestLocation !== undefined) {
          publishedHistoryLocations.delete(oldestLocation)
          pageUsage.delete(oldestLocation)
        }
      }
      historyEndReason.value = complete.endReason
      blockedBySourceGap.value = false
      historyTimeBased = complete.nextBeforeTime !== undefined
      historyBefore.value = complete.nextBeforeTime ?? complete.nextBefore
    }
    clearTimeout(pendingTimer)
    failedGap = undefined
    historyState.value = historyBefore.value || revisitLocation ? 'idle' : 'end'
    pendingAttempt = undefined
    pendingBefore = undefined
    pendingGapBefore = undefined
    historyParts.clear()
    if (resumeHistoryRecovery()) return
    if (complete.gapId) {
      if (complete.gapResult === 'RESOLVED') {
        for (const [key, state] of Object.entries(availability.value)) {
          if (state.gapId === complete.gapId) delete availability.value[key]
        }
      }
      if (complete.gapNextBefore) gapPositions.set(complete.gapId, complete.gapNextBefore)
      else gapPositions.delete(complete.gapId)
      if (earlierAfterGap) {
        cancelEarlierDemand()
        loadEarlier()
        if (pendingBefore) return
      }
    }
    if (chartState.value === 'EMPTY' && bars.value.length) chartState.value = 'READY'
    if (choice.value?.interval === 'SECOND') {
      startWaitingGap(complete.gapNextBefore ? undefined : complete.gapId)
    } else {
      fillSelectedRange()
    }
  }

  function fillSelectedRange() {
    if (!choice.value || choice.value.interval === 'SECOND') return
    if (historyTimeBased) {
      requestContext()
      return
    }
    const target = choice.value.startDate ?? subtractMonths(koreanToday(), choice.value.rangeMonths)
    if (historyBefore.value && target && historyBefore.value > target) {
      fillingRange = true
      loadEarlier()
      return
    }
    if (fillingRange) {
      fillingRange = false
      fitRevision.value++
    }
    requestContext()
  }

  function datedSelection() {
    return Boolean(choice.value?.startDate)
  }

  // 지표 표시 여부와 무관하게 확보해 지표를 켤 때 추가 대기가 없게 한다.
  function requestContext() {
    if (!choice.value || choice.value.interval === 'SECOND' || pendingBefore || recovery.value || fillingRange
      || revisitLocation || contextPromoted || contextState !== 'idle' || contextBars.value.length >= indicatorWarmup) return
    const oldest = bars.value[0]
    if (!oldest) return
    if (contextBefore) {
      requestHistory(contextBefore, contextTimeBased ? 'beforeTime' : 'before', false, 'CONTEXT')
    } else if (contextBars.value.length) {
      contextState = 'exhausted'
    } else if (datedSelection()) {
      // 지정 기간은 시작일에서 표시 이력이 끝나므로 보유한 가장 오래된 표시 봉부터 이어 받는다.
      if (!historyBefore.value) requestHistory(barKey(oldest), 'before', false, 'CONTEXT')
    } else if (historyBefore.value) {
      requestHistory(historyBefore.value, historyTimeBased ? 'beforeTime' : 'before', false, 'CONTEXT')
    } else if (historyState.value === 'end') {
      contextState = 'exhausted'
    }
    // 과거 커서를 아직 모르면(첫 스냅숏 직후) 포기하지 않고, 커서가 오면 다시 불린다.
  }

  function completeContext(complete: Complete, data: Bar[]) {
    const first = bars.value[0] ? barKey(bars.value[0]) : undefined
    const known = new Set(contextBars.value.map(barKey))
    const rows = data.filter(row => retained(row) && (!first || barKey(row) < first) && !known.has(barKey(row)))
      .sort((a, b) => barKey(a).localeCompare(barKey(b)))
    contextBars.value = mergeBars(rows, contextBars.value)
    historyParts.clear()
    if (complete.partial) return

    const next = complete.nextBeforeTime ?? complete.nextBefore
    const requested = pendingBefore
    if (requested && pendingKey !== 'gapId' && !datedSelection()) {
      contextPages.push({ before: requested, key: pendingKey, from: next ?? (rows[0] ? barKey(rows[0]) : requested) })
    }
    contextBefore = next
    contextTimeBased = complete.nextBeforeTime !== undefined
    contextEndReason = complete.endReason
    // 빈 페이지가 이어지면 공급자 이력이 끝난 것으로 보고 더 요청하지 않는다.
    if (!next || !rows.length) contextState = 'exhausted'
    finishPending()
    continueAfterContext()
  }

  function finishPending() {
    clearTimeout(pendingTimer)
    pendingAttempt = undefined
    pendingBefore = undefined
    pendingGapBefore = undefined
    pendingPurpose = 'DISPLAY'
    historyParts.clear()
  }

  function continueAfterContext() {
    if (earlierAfterContext) {
      earlierAfterContext = false
      loadEarlier()
      if (pendingBefore) return
    }
    requestContext()
  }

  // 프리셋·시간형은 계산용 봉이 곧 다음 과거 페이지이므로 왼쪽 이동 때 요청 없이 표시 이력으로 옮긴다.
  // 이후의 왼쪽 구간은 기존 과거 선조회가 이어 받으므로 계산용 봉을 다시 확보하지 않는다.
  function promoteContext() {
    if (datedSelection() || !contextBars.value.length) return false
    const rows = [...contextBars.value]
    contextBars.value = []
    if (!mergeOlder(rows)) {
      contextBars.value = rows
      return false
    }
    for (const page of contextPages) {
      publishedHistoryLocations.set(page.before, page.key)
      pageUsage.set(page.before, { from: page.from, used: 0 })
    }
    historyTimeBased = contextTimeBased
    historyBefore.value = contextBefore
    historyEndReason.value = contextEndReason
    historyState.value = contextBefore ? 'idle' : 'end'
    clearContext()
    contextPromoted = true
    return true
  }

  function assemble(complete: Complete, received: Map<number, Part>) {
    const data: Bar[] = []
    for (let index = 0; index < complete.partCount; index++) {
      const part = received.get(index)
      if (!part || part.snapshotId !== complete.snapshotId || part.chartRevision !== complete.chartRevision
          || part.partCount !== complete.partCount) {
        return undefined
      }
      data.push(...part.bars)
    }
    return data.length === complete.barCount && data.length <= 192 ? data : undefined
  }

  function completeChart(complete: Complete) {
    const data = assemble(complete, parts)
    parts = new Map()
    if (!data) {
      retry()
      return
    }
    if (replacingChart) {
      olderBars.value = []
      replacingChart = false
    }
    keepVisitedTail(data)
    updateWindow()
    recentBars.value = data.filter(retained)
    if ((historyState.value === 'idle' || choice.value?.interval === 'SECOND') && !pendingBefore) {
      historyTimeBased = complete.nextBeforeTime !== undefined
      historyBefore.value = complete.nextBeforeTime ?? complete.nextBefore
      if (!resumeHistoryRecovery()) fillSelectedRange()
    } else {
      requestContext()
    }
    chartRevision = complete.chartRevision
    chartObservedAt.value = complete.observedAt
    chartState.value = retentionFrom === Number.POSITIVE_INFINITY ? 'INTERRUPTED' : recentBars.value.length ? 'READY' : 'EMPTY'
  }

  function applyPatch(event: Patch) {
    if (event.fromRevision !== chartRevision || event.chartRevision <= chartRevision || event.bars.length > 8) {
      retry()
      return
    }
    const next = new Map(recentBars.value.map(bar => [barKey(bar), bar]))
    event.bars.forEach(bar => next.set(barKey(bar), bar))
    const replacement = [...next.entries()].filter(([key]) => key >= event.firstKey)
      .sort(([a], [b]) => a.localeCompare(b)).map(([, bar]) => bar)
    keepVisitedTail(replacement)
    recentBars.value = replacement.filter(retained)
    chartRevision = event.chartRevision
    chartObservedAt.value = event.observedAt
    chartState.value = retentionFrom === Number.POSITIVE_INFINITY ? 'INTERRUPTED' : 'READY'
  }

  function applyBar(event: Upsert) {
    const last = recentBars.value[recentBars.value.length - 1]
    if (event.fromRevision !== chartRevision || event.chartRevision <= chartRevision
        || (last && barKey(event.bar) < barKey(last))) {
      retry()
      return
    }
    const next = last && barKey(last) === barKey(event.bar)
      ? [...recentBars.value.slice(0, -1), event.bar]
      : [...recentBars.value, event.bar]
    recentBars.value = next.filter(retained)
    chartRevision = event.chartRevision
    chartObservedAt.value = event.observedAt
    chartState.value = retentionFrom === Number.POSITIVE_INFINITY ? 'INTERRUPTED' : 'READY'
  }

  function resumeChart() {
    if (document.visibilityState === 'visible') updateWindow()
  }

  return { quote, bars, contextBars, chartObservedAt, quoteState, subscriptionState, chartState, historyState, correctionPending, correctionFailed, retryCorrection, sourceGap, unverifiedRanges, historyBudgetExceeded, historyBoundaryUnverified, historyBoundaryReached, historyRetentionMoved, fitRevision, recordVisibleStart, loadEarlier, cancelEarlierDemand, releaseHistoryAwayFromLatest, setChoice, resumeChart, retry, stop }
})
