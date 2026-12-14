import { onMounted, onUnmounted, ref } from 'vue'
import { getPopularStocks } from '@/api/stock'
import { ApiError } from '@/api/errors'
import type { PopularStockSnapshot, Trade } from '@/types/stock'
import { compareTime, mergeRanking, mergeTrade, validTrade } from './quoteMerge'
import { usePriceFlash } from './usePriceFlash'

function parse(event: MessageEvent<string>) {
  try {
    return JSON.parse(event.data)
  } catch {
    return null
  }
}

export function useHomeQuotes() {
  const snapshot = ref<PopularStockSnapshot>()
  const state = ref<'loading' | 'ready' | 'preparing' | 'failed'>('loading')
  const connection = ref('연결 대기')
  const delayed = ref(new Set<string>())
  const { flashes, flash, retain } = usePriceFlash()
  let source: EventSource | undefined
  let timer: number | undefined
  let request: AbortController | undefined
  let recovering = false
  let suppliesStatus = false
  const pending = new Map<string, Trade>()

  function receive(trade: Trade) {
    if (!validTrade(trade)) return
    const row = snapshot.value?.items.find((item) => item.stockCode === trade.stockCode)
    if (row) {
      const old = row.currentPrice
      if (mergeTrade(row, trade)) flash(row.stockCode, old, row.currentPrice)
    } else if (request) {
      const prev = pending.get(trade.stockCode)
      if (prev ? compareTime(trade.observedAt, prev.observedAt) >= 0 : pending.size < 200)
        pending.set(trade.stockCode, trade)
    }
  }

  const session = ref('장 상태 확인 중')
  const stopped = ref(false)
  function invalidateRequest() {
    request?.abort()
    request = undefined
    pending.clear()
  }

  function retry() {
    if (stopped.value) connect()
  }

  function connect() {
    if (typeof EventSource === 'undefined') return
    stopped.value = false
    invalidateRequest()
    source?.close()
    const stream = new EventSource('/api/sse/public')
    source = stream
    recovering = suppliesStatus
    connection.value = '연결 중'
    stream.onopen = () => {
      if (source !== stream) return
      // 기존 서버는 정상 접속 시 공급 상태를 보내지 않아 순위 조회를 계속한다.
      recovering = suppliesStatus
      connection.value = suppliesStatus ? '연결 중' : '공급 상태 확인 중'
    }
    stream.onerror = () => {
      if (source !== stream) return
      invalidateRequest()
      recovering = true
      stopped.value = stream.readyState === 2
      connection.value = stopped.value ? '시세 연결 중단' : '연결 끊김 · 자동 재연결 중'
    }
    stream.addEventListener('market-status', (event: MessageEvent<string>) => {
      if (source !== stream) return
      const data = parse(event)
      if (data?.session !== 'KRX_REGULAR') return
      session.value =
        data.status === 'CLOSED' ? '장 마감' : data.status === 'OPEN' ? '정규장' : '장 상태 확인 중'
    })
    stream.addEventListener('stock-trade', (event: MessageEvent<string>) => {
      if (source === stream) receive(parse(event))
    })
    stream.addEventListener('subscription-delay', (event: MessageEvent<string>) => {
      const codes = parse(event)?.stockCodes
      if (
        source === stream &&
        Array.isArray(codes) &&
        codes.every((code) => typeof code === 'string')
      )
        delayed.value = new Set(codes)
    })
    stream.addEventListener('realtime-status', (event: MessageEvent<string>) => {
      if (source !== stream) return
      suppliesStatus = true
      const status = parse(event)?.status
      recovering = status !== 'READY' && status !== 'IDLE'
      if (recovering) invalidateRequest()
      stopped.value = status === 'UNAVAILABLE'
      if (status === 'IDLE') {
        invalidateRequest()
        connection.value = '구독 대기'
        return
      }
      connection.value =
        status === 'READY'
          ? '스트림 연결됨'
          : stopped.value
            ? '시세 연결 중단'
            : status === 'RECOVERING'
              ? '시세 복구 중 · 자동 재연결 중'
              : '연결 중'
    })
  }

  async function fetchRanking(initial: boolean) {
    if (!initial && (request || (source && source.readyState !== EventSource.OPEN) || recovering))
      return
    if (initial) {
      window.clearInterval(timer)
      timer = window.setInterval(() => {
        if (source) void fetchRanking(false)
      }, 30000)
    }
    const controller = new AbortController()
    request = controller
    pending.clear()
    try {
      const result = await getPopularStocks(controller.signal)
      if (controller !== request) return
      if (!initial && (recovering || result.rankingStatus === 'STALE')) {
        if (!recovering && snapshot.value) snapshot.value.rankingStatus = 'STALE'
        return
      }
      snapshot.value = mergeRanking(result, snapshot.value)
      retain(new Set(snapshot.value.items.map((item) => item.stockCode)))
      for (const row of snapshot.value.items) {
        const latest = pending.get(row.stockCode)
        if (latest) mergeTrade(row, latest)
      }
      state.value = 'ready'
      if (initial) connect()
    } catch (error) {
      if (request !== controller) return
      if (snapshot.value) snapshot.value.rankingStatus = 'STALE'
      else
        state.value =
          error instanceof ApiError && error.code === 'POPULAR_RANKING_NOT_READY'
            ? 'preparing'
            : 'failed'
    } finally {
      if (request === controller) {
        request = undefined
        pending.clear()
      }
    }
  }
  function load() {
    if (snapshot.value) return fetchRanking(false)
    state.value = 'loading'
    return fetchRanking(true)
  }
  onMounted(load)
  onUnmounted(() => {
    invalidateRequest()
    window.clearInterval(timer)
    source?.close()
    source = undefined
    retain(new Set())
  })
  return { snapshot, state, connection, delayed, flashes, load, session, stopped, retry }
}
