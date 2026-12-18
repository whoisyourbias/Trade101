import { computed, onScopeDispose, reactive, shallowReactive, shallowRef } from 'vue'
import { ApiError } from '@/api/errors'
import { getOrderExecutions, getUnfilledOrders } from '@/api/order'
import { useAuthStore } from '@/stores/auth'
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
}

type PageQuery<T> = (filter: OrderHistoryFilter, cursor?: string, signal?: AbortSignal) => Promise<OrderPage<T>>

export const invalidStockCodeMessage = '종목코드는 숫자와 영문 대문자 6자리로 입력해 주세요.'

function queryError(error: unknown) {
  return error instanceof ApiError ? error : new ApiError('UNKNOWN_ERROR', '주문 내역 조회에 실패했습니다.')
}

function isAccessError(error: ApiError) {
  return error.status === 401 || error.code === 'KIWOOM_CONNECTION_REQUIRED'
}

function createTab<T>(query: PageQuery<T>, filter: OrderHistoryFilter, onAccessError: (error: ApiError) => void) {
  const state = shallowReactive<OrderHistoryTabState<T>>({
    pages: [], status: 'idle', error: null, failedRequest: null, generation: 0,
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
    try {
      const page = await query({ ...filter }, cursor, current.signal)
      if (generation !== state.generation) return
      state.pages = cursor === undefined ? [page] : [...state.pages, page]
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
  const activeTab = shallowRef<OrderHistoryTab>('unfilled')
  const filter = reactive<OrderHistoryFilter>({ stockCode: '', side: 'ALL' })
  const draft = reactive<OrderHistoryFilter>({ stockCode: '', side: 'ALL' })
  const filterError = shallowRef('')
  const accessRecovery = shallowRef(false)

  const unfilledTab = createTab<UnfilledOrderItem>(getUnfilledOrders, filter, handleAccessError)
  const executionTab = createTab<OrderExecutionItem>(getOrderExecutions, filter, handleAccessError)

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

  function selectTab(tab: OrderHistoryTab) {
    if (tab === activeTab.value) return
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

  onScopeDispose(() => {
    unfilledTab.reset()
    executionTab.reset()
  })

  return {
    activeTab, filter, draft, filterError, accessRecovery,
    unfilled: unfilledTab.state, executions: executionTab.state,
    unfilledRows: unfilledTab.rows, executionRows: executionTab.rows, canLoadMore,
    start, selectTab, applyFilter, refreshVisible, refreshUnfilled, retry, loadMore,
  }
}
