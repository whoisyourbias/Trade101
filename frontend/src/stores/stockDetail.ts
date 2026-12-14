import { defineStore } from 'pinia'
import { ref, watch } from 'vue'
import type { EventSourceMessage } from 'eventsource-parser'
import { ApiError } from '@/api/errors'
import { releaseStockDetail, selectStockDetail } from '@/api/stockDetail'
import type { AreaState, Bar, DetailEnvelope, Quote, Selection, Snapshot, StockChoice } from '@/types/stockDetail'
import { useMemberSseStore } from './memberSse'

type Part = Snapshot & { partIndex: number; bars: Bar[] }
type Complete = Snapshot & { barCount: number; observedAt: string }
type Upsert = { fromRevision: number; chartRevision: number; bar: Bar; observedAt: string }

export const useStockDetailStore = defineStore('stockDetail', () => {
  const stream = useMemberSseStore()
  const quote = ref<Quote>()
  const bars = ref<Bar[]>([])
  const chartObservedAt = ref<string>()
  const quoteState = ref<AreaState>('LOADING')
  const chartState = ref<AreaState>('LOADING')
  const choice = ref<StockChoice>()
  let active: Selection | undefined
  let sequence = 0
  let version = 0
  let chartRevision = 0
  let parts = new Map<number, Part>()
  let stopListening: (() => void) | undefined
  let readyTimer: ReturnType<typeof setTimeout> | undefined
  let upstreamRecovering = false

  function clear() {
    quote.value = undefined
    bars.value = []
    chartObservedAt.value = undefined
    quoteState.value = 'LOADING'
    chartState.value = 'LOADING'
  }

  function setChoice(next: StockChoice) {
    if (choice.value?.stockCode === next.stockCode && choice.value.interval === next.interval
        && choice.value.rangeMonths === next.rangeMonths) return
    clear()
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
        || payload.rangeMonths !== active.rangeMonths) return
    if (message.event === 'stock-detail-sync') {
      if (payload.syncVersion <= version) return
      version = payload.syncVersion
      parts.clear()
      chartRevision = 0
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
      case 'stock-detail-chart-complete':
        completeChart(payload as DetailEnvelope & Complete)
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
              bars.value = []
              chartObservedAt.value = undefined
            }
            chartState.value = state
          }
        }
      }
    }
  }

  function completeChart(complete: Complete) {
    const data: Bar[] = []
    for (let index = 0; index < complete.partCount; index++) {
      const part = parts.get(index)
      if (!part || part.snapshotId !== complete.snapshotId || part.chartRevision !== complete.chartRevision
          || part.partCount !== complete.partCount) {
        retry()
        return
      }
      data.push(...part.bars)
    }
    parts = new Map()
    if (data.length !== complete.barCount || data.length > 192) {
      retry()
      return
    }
    bars.value = data
    chartRevision = complete.chartRevision
    chartObservedAt.value = complete.observedAt
    chartState.value = data.length ? 'READY' : 'EMPTY'
  }

  function applyBar(event: Upsert) {
    const last = bars.value[bars.value.length - 1]
    if (event.fromRevision !== chartRevision || event.chartRevision <= chartRevision
        || (last && event.bar.startDate < last.startDate)) {
      retry()
      return
    }
    bars.value = last?.startDate === event.bar.startDate
      ? [...bars.value.slice(0, -1), event.bar]
      : [...bars.value, event.bar]
    chartRevision = event.chartRevision
    chartObservedAt.value = event.observedAt
    chartState.value = 'READY'
  }

  return { quote, bars, chartObservedAt, quoteState, chartState, setChoice, retry, stop }
})
