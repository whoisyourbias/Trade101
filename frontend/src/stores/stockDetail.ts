import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import type { EventSourceMessage } from 'eventsource-parser'
import { ApiError } from '@/api/errors'
import { releaseStockDetail, requestStockHistory, selectStockDetail } from '@/api/stockDetail'
import type { AreaState, Bar, DetailEnvelope, Quote, Selection, Snapshot, StockChoice } from '@/types/stockDetail'
import { koreanToday, subtractMonths } from '@/utils/stockChartDates'
import { useMemberSseStore } from './memberSse'

type Part = Snapshot & { partIndex: number; bars: Bar[] }
type Complete = Snapshot & { barCount: number; observedAt: string; before?: string; nextBefore?: string }
function barKey(bar: Bar) { return bar.time ?? bar.startDate }

type Upsert = { fromRevision: number; chartRevision: number; bar: Bar; observedAt: string }
type Patch = Omit<Upsert, 'bar'> & { bars: Bar[]; firstKey: string }

export const useStockDetailStore = defineStore('stockDetail', () => {
  const stream = useMemberSseStore()
  const quote = ref<Quote>()
  const recentBars = ref<Bar[]>([])
  const olderBars = ref<Bar[]>([])
  const bars = computed(() => {
    const first = recentBars.value[0] ? barKey(recentBars.value[0]) : undefined
    return [...olderBars.value.filter(bar => !first || barKey(bar) < first), ...recentBars.value]
  })
  const historyBefore = ref<string>()
  const historyState = ref<'idle' | 'loading' | 'error' | 'end'>('idle')
  const historyParts = new Map<number, Part>()
  const fitRevision = ref(0)
  let fillingRange = false
  let pendingBefore: string | undefined

  function resetHistory() {
    fillingRange = false
    historyBefore.value = undefined
    historyState.value = 'idle'
    pendingBefore = undefined
    historyParts.clear()
  }
  const chartObservedAt = ref<string>()
  const quoteState = ref<AreaState>('LOADING')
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
    quote.value = undefined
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
    if (choice.value?.stockCode === next.stockCode && quoteState.value !== 'ACCESS_LOST') {
      recentBars.value = []
      olderBars.value = []
      resetHistory()
      chartObservedAt.value = undefined
      chartState.value = 'LOADING'
    } else {
      clear()
    }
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
      if (active !== request) return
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
    }
  }, { flush: 'sync' })

  function receive(message: EventSourceMessage) {
    if (message.event === 'realtime-status') {
      const { status } = JSON.parse(message.data) as { status: string }
      if (status === 'RECOVERING') {
        upstreamRecovering = true
        clearTimeout(readyTimer)
        interrupt()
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
      if (payload.syncVersion <= version) return
      version = payload.syncVersion
      parts.clear()
      chartRevision = 0
      replacingChart = true
      resetHistory()
      upstreamRecovering = false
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
      case 'stock-detail-history-part': {
        const part = payload as DetailEnvelope & Part
        if (pendingBefore && part.partCount >= 1 && part.partCount <= 192
            && part.partIndex >= 0 && part.partIndex < part.partCount) {
          historyParts.set(part.partIndex, part)
        }
        break
      }
      case 'stock-detail-history-complete':
        completeHistory(payload as DetailEnvelope & Complete)
        break
      case 'stock-detail-history-error':
        if ((payload as DetailEnvelope & { before: string }).before === pendingBefore) failHistory()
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

  function loadEarlier() {
    const before = historyBefore.value
    const request = active
    if (!request || !before || pendingBefore || version === 0 || upstreamRecovering) return
    const requestVersion = version
    pendingBefore = before
    historyState.value = 'loading'
    void requestStockHistory(request, requestVersion, before).catch((error: unknown) => {
      if (request !== active || requestVersion !== version || pendingBefore !== before) return
      if (error instanceof ApiError && (error.status === 401 || error.code === 'KIWOOM_CONNECTION_REQUIRED')) {
        accessLost()
      } else {
        failHistory()
      }
    })
  }

  function failHistory() {
    pendingBefore = undefined
    historyParts.clear()
    historyState.value = 'error'
  }

  function completeHistory(complete: Complete) {
    if (!pendingBefore || complete.before !== pendingBefore) return
    const data = assemble(complete, historyParts)
    if (!data) {
      failHistory()
      return
    }
    const byDate = new Map(olderBars.value.map(bar => [bar.startDate, bar]))
    data.forEach(bar => byDate.set(bar.startDate, bar))
    olderBars.value = [...byDate.values()].sort((a, b) => a.startDate.localeCompare(b.startDate))
    historyBefore.value = complete.nextBefore
    historyState.value = complete.nextBefore ? 'idle' : 'end'
    pendingBefore = undefined
    historyParts.clear()
    if (chartState.value === 'EMPTY' && bars.value.length) chartState.value = 'READY'
    fillSelectedRange()
  }

  function fillSelectedRange() {
    if (!choice.value) return
    const target = choice.value.startDate ?? subtractMonths(koreanToday(), choice.value.rangeMonths)
    if (historyBefore.value && target && historyBefore.value > target) {
      fillingRange = true
      loadEarlier()
    } else if (fillingRange) {
      fillingRange = false
      fitRevision.value++
    }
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
    recentBars.value = data
    if (historyState.value === 'idle' && !pendingBefore) {
      historyBefore.value = complete.nextBefore
      fillSelectedRange()
    }
    chartRevision = complete.chartRevision
    chartObservedAt.value = complete.observedAt
    chartState.value = data.length ? 'READY' : 'EMPTY'
  }

  function applyPatch(event: Patch) {
    if (event.fromRevision !== chartRevision || event.chartRevision <= chartRevision || event.bars.length > 8) {
      retry()
      return
    }
    const next = new Map(recentBars.value.map(bar => [barKey(bar), bar]))
    event.bars.forEach(bar => next.set(barKey(bar), bar))
    recentBars.value = [...next.entries()].filter(([key]) => key >= event.firstKey)
      .sort(([a], [b]) => a.localeCompare(b)).map(([, bar]) => bar)
    chartRevision = event.chartRevision
    chartObservedAt.value = event.observedAt
    chartState.value = 'READY'
  }

  function applyBar(event: Upsert) {
    const last = recentBars.value[recentBars.value.length - 1]
    if (event.fromRevision !== chartRevision || event.chartRevision <= chartRevision
        || (last && barKey(event.bar) < barKey(last))) {
      retry()
      return
    }
    recentBars.value = last && barKey(last) === barKey(event.bar)
      ? [...recentBars.value.slice(0, -1), event.bar]
      : [...recentBars.value, event.bar]
    chartRevision = event.chartRevision
    chartObservedAt.value = event.observedAt
    chartState.value = 'READY'
  }

  return { quote, bars, chartObservedAt, quoteState, chartState, historyState, fitRevision, loadEarlier, setChoice, retry, stop }
})
