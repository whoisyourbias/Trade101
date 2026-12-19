import { computed, onScopeDispose, reactive, shallowReactive, shallowRef, watch } from 'vue'
import { ApiError } from '@/api/errors'
import { getOrderExecutions, getUnfilledOrders } from '@/api/order'
import { useAuthStore } from '@/stores/auth'
import { orderStatusLabels, useOrderStore } from '@/stores/order'
import type { OrderExecutionItem, OrderHistoryFilter, OrderPage, UnfilledOrderItem } from '@/types/order'
import { isStockCode } from '@/utils/stockCode'

export type OrderHistoryTab = 'unfilled' | 'executions'
export type OrderHistoryStatus = 'idle' | 'loading' | 'refreshing' | 'loading-more' | 'ready' | 'error'

export interface OrderHistoryTabState<T> {
  pages: OrderPage<T>[]
  status: OrderHistoryStatus
  error: ApiError | null
  failedRequest: 'first' | 'more' | null
  generation: number
  baselineSequence: number
}

export interface UnfilledOrderRow extends UnfilledOrderItem {
  liveFilledQuantity: number | null
  changeBlocked: boolean
}

type PageQuery<T> = (filter: OrderHistoryFilter, cursor?: string, signal?: AbortSignal) => Promise<OrderPage<T>>

const executionRefreshDelay = 3000

export const invalidStockCodeMessage = '종목코드는 숫자와 영문 대문자 6자리로 입력해 주세요.'

function queryError(error: unknown) {
  return error instanceof ApiError ? error : new ApiError('UNKNOWN_ERROR', '주문 내역 조회에 실패했습니다.')
}

function isAccessError(error: ApiError) {
  return error.status === 401 || error.code === 'KIWOOM_CONNECTION_REQUIRED'
}

function createTab<T>(query: PageQuery<T>, filter: OrderHistoryFilter, onAccessError: (error: ApiError) => void,
  currentSequence: () => number) {
  const state = shallowReactive<OrderHistoryTabState<T>>({
    pages: [], status: 'idle', error: null, failedRequest: null, generation: 0, baselineSequence: 0,
  })
  let controller: AbortController | undefined

  const rows = computed(() => state.pages.flatMap(page => page.items))
  const canLoadMore = computed(() => {
    const last = state.pages[state.pages.length - 1]
    const settled = state.status === 'ready' || (state.status === 'error' && state.failedRequest === 'more')
    return settled && !!last?.hasMore && !!last.nextCursor
  })

  function cancel() {
    controller?.abort()
    controller = undefined
    state.generation++
  }

  function reset() {
    cancel()
    state.pages = []
    state.status = 'idle'
    state.error = null
    state.failedRequest = null
  }

  async function request(cursor?: string) {
    cancel()
    const current = new AbortController()
    controller = current
    const generation = state.generation
    // 요청 시작 전 이벤트는 새 응답보다 오래된 값일 수 있으므로, 새 응답을 반영할 때만 기준을 올린다.
    const requestedSequence = currentSequence()
    try {
      const page = await query({ ...filter }, cursor, current.signal)
      if (generation !== state.generation) return
      if (cursor === undefined) {
        state.pages = [page]
        state.baselineSequence = requestedSequence
      } else {
        state.pages = [...state.pages, page]
      }
      state.status = 'ready'
    } catch (cause) {
      if (generation !== state.generation) return
      const error = queryError(cause)
      if (isAccessError(error)) {
        onAccessError(error)
        return
      }
      state.error = error
      state.failedRequest = cursor === undefined ? 'first' : 'more'
      state.status = 'error'
    } finally {
      if (controller === current) controller = undefined
    }
  }

  function loadFirst(keepRows: boolean) {
    if (!keepRows) state.pages = []
    state.status = state.pages.length > 0 ? 'refreshing' : 'loading'
    state.error = null
    state.failedRequest = null
    void request()
  }

  function loadMore() {
    const cursor = state.pages[state.pages.length - 1]?.nextCursor
    if (!canLoadMore.value || !cursor) return
    state.status = 'loading-more'
    state.error = null
    state.failedRequest = null
    void request(cursor)
  }

  return { state, rows, canLoadMore, loadFirst, loadMore, reset }
}

export function useOrderHistory() {
  const auth = useAuthStore()
  const orders = useOrderStore()
  const releaseOrders = orders.acquire()
  const activeTab = shallowRef<OrderHistoryTab>('unfilled')
  const filter = reactive<OrderHistoryFilter>({ stockCode: '', side: 'ALL' })
  const draft = reactive<OrderHistoryFilter>({ stockCode: '', side: 'ALL' })
  const filterError = shallowRef('')
  const accessRecovery = shallowRef(false)

  const currentSequence = () => orders.sequence
  const unfilledTab = createTab<UnfilledOrderItem>(getUnfilledOrders, filter, handleAccessError, currentSequence)
  const executionTab = createTab<OrderExecutionItem>(getOrderExecutions, filter, handleAccessError, currentSequence)
  let executionTimer: ReturnType<typeof setTimeout> | undefined

  const unfilledRows = computed<UnfilledOrderRow[]>(() => unfilledTab.rows.value.map((item) => {
    const update = orders.latest(item.orderNumber, unfilledTab.state.baselineSequence)
    if (!update) return { ...item, liveFilledQuantity: null, changeBlocked: false }
    const remainingQuantity = update.remainingQuantity ?? item.remainingQuantity
    return {
      ...item,
      orderStatusLabel: orderStatusLabels[update.status],
      remainingQuantity,
      liveFilledQuantity: update.cumulativeFilledQuantity,
      changeBlocked: remainingQuantity === 0,
    }
  }))

  function visibleTab() {
    return activeTab.value === 'unfilled' ? unfilledTab : executionTab
  }

  function handleAccessError() {
    unfilledTab.reset()
    executionTab.reset()
    accessRecovery.value = true
    // 세션이 바뀌면 화면이 로그인·계좌 연결 안내로 이동한다.
    void auth.refreshAfterPending().catch(() => undefined)
  }

  function start() {
    accessRecovery.value = false
    visibleTab().loadFirst(false)
  }

  function clearExecutionTimer() {
    clearTimeout(executionTimer)
    executionTimer = undefined
  }

  function selectTab(tab: OrderHistoryTab) {
    if (tab === activeTab.value) return
    clearExecutionTimer()
    visibleTab().reset()
    activeTab.value = tab
    visibleTab().loadFirst(false)
  }

  function applyFilter() {
    const stockCode = draft.stockCode.trim().toUpperCase()
    draft.stockCode = stockCode
    if (stockCode !== '' && !isStockCode(stockCode)) {
      filterError.value = invalidStockCodeMessage
      return
    }
    filterError.value = ''
    filter.stockCode = stockCode
    filter.side = draft.side
    visibleTab().loadFirst(false)
  }

  function refreshVisible() {
    if (accessRecovery.value) return
    visibleTab().loadFirst(true)
  }

  function refreshUnfilled() {
    if (activeTab.value === 'unfilled') refreshVisible()
  }

  function retry() {
    if (accessRecovery.value) {
      start()
      return
    }
    const tab = visibleTab()
    if (tab.state.failedRequest === 'more') tab.loadMore()
    else tab.loadFirst(true)
  }

  function loadMore() {
    visibleTab().loadMore()
  }

  const canLoadMore = computed(() => visibleTab().canLoadMore.value)

  watch(() => orders.resyncVersion, () => refreshVisible())

  watch(() => orders.executionVersion, () => {
    // 체결 탭이 숨어 있는 동안의 체결은 탭 전환 조회로 반영한다.
    if (activeTab.value !== 'executions' || accessRecovery.value || executionTimer) return
    executionTimer = setTimeout(() => {
      executionTimer = undefined
      if (activeTab.value === 'executions') refreshVisible()
    }, executionRefreshDelay)
  })

  onScopeDispose(() => {
    clearExecutionTimer()
    unfilledTab.reset()
    executionTab.reset()
    releaseOrders()
  })

  return {
    activeTab, filter, draft, filterError, accessRecovery,
    unfilled: unfilledTab.state, executions: executionTab.state,
    unfilledRows, executionRows: executionTab.rows, canLoadMore, orders,
    start, selectTab, applyFilter, refreshVisible, refreshUnfilled, retry, loadMore,
  }
}
