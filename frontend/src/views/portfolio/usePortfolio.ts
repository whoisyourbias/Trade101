import { computed, onScopeDispose, reactive, shallowRef, watch } from 'vue'
import { getBalance, getDeposit } from '@/api/account'
import { ApiError } from '@/api/errors'
import { useAuthStore } from '@/stores/auth'
import { useMemberSseStore } from '@/stores/memberSse'
import type { BalancePage, Deposit } from '@/types/account'

function queryState<T>() {
  return {
    result: null as T | null,
    pending: false,
    error: null as ApiError | null,
    stale: false,
    initialSettled: false,
  }
}

type AccountRequest = {
  controller: AbortController
  fromRefreshAll: boolean
}

function queryError(error: unknown) {
  return error instanceof ApiError ? error : new ApiError('UNKNOWN_ERROR', '계좌 조회에 실패했습니다.')
}

export function usePortfolio() {
  const auth = useAuthStore()
  const sse = useMemberSseStore()
  const memberId = computed(() =>
    auth.session.authenticated && auth.session.kiwoomConnectionStatus === 'CONNECTED'
      ? auth.session.memberId : null,
  )
  const balance = reactive({ ...queryState<BalancePage[]>(), nextPageFailed: false })
  const deposit = reactive(queryState<Deposit>())
  const latestBalance = computed(() => {
    const pages = balance.result
    return pages?.[pages.length - 1]
  })
  const accessRecovery = shallowRef(false)
  const sessionCheck = shallowRef<'ready' | 'checking' | 'failed'>('ready')
  const needsRefresh = shallowRef(false)
  const refreshInterrupted = shallowRef(false)
  function isBrowserInterrupted(status: typeof sse.status) {
    return status === 'interrupted' || status === 'occupied' || status === 'denied'
  }
  const notificationsInterrupted = computed(() => isBrowserInterrupted(sse.status) || sse.upstreamRecovering)
  const canReconnect = computed(() => sse.status === 'occupied' || sse.status === 'denied')
  let sessionCheckGeneration = 0
  let changeVersion = 0
  const loadingNextPage = shallowRef(false)
  const refreshBlocked = computed(() => deposit.pending || (balance.pending && !loadingNextPage.value))
  let balanceRequest: (AccountRequest & { retryError: ApiError | null; retryNextPageFailed: boolean }) | undefined
  let depositRequest: (AccountRequest & { retryError: ApiError | null }) | undefined

  function cancelQueries() {
    balanceRequest?.controller.abort()
    depositRequest?.controller.abort()
    balanceRequest = undefined
    depositRequest = undefined
    balance.pending = false
    loadingNextPage.value = false
    deposit.pending = false
  }

  function reset() {
    cancelQueries()
    Object.assign(balance, queryState<BalancePage[]>())
    balance.nextPageFailed = false
    Object.assign(deposit, queryState<Deposit>())
    accessRecovery.value = false
    needsRefresh.value = false
    refreshInterrupted.value = false
  }

  function canQuery() {
    return !!memberId.value && sessionCheck.value === 'ready'
  }

  function handleAccessError(error: ApiError) {
    if (error.status !== 401 && error.code !== 'KIWOOM_CONNECTION_REQUIRED') return false
    reset()
    accessRecovery.value = true
    void recheckSession()
    return true
  }

  async function loadBalance(cursor?: string, intent?: 'refresh-all' | 'retry') {
    if (!canQuery() || balance.pending) return
    const request = {
      controller: new AbortController(),
      fromRefreshAll: intent === 'refresh-all',
      retryError: intent === 'retry' ? balance.error : null,
      retryNextPageFailed: intent === 'retry' && balance.nextPageFailed,
    }
    balanceRequest = request
    const requestedAtVersion = changeVersion
    loadingNextPage.value = cursor !== undefined
    balance.pending = true
    balance.error = null
    balance.nextPageFailed = false
    try {
      const page = await getBalance(cursor, request.controller.signal)
      if (balanceRequest !== request) return
      balance.result = cursor === undefined ? [page] : [...(balance.result ?? []), page]
      balance.stale = false
      if (cursor === undefined && requestedAtVersion === changeVersion
        && sse.status === 'ready' && !notificationsInterrupted.value) {
        needsRefresh.value = false
      }
    } catch (cause) {
      if (balanceRequest !== request) return
      const error = queryError(cause)
      if (handleAccessError(error)) return
      balance.error = error
      balance.nextPageFailed = cursor !== undefined
      if (cursor === undefined || error.code === 'INVALID_INPUT') balance.stale = balance.result !== null
    } finally {
      if (balanceRequest === request) {
        balanceRequest = undefined
        balance.initialSettled = true
        balance.pending = false
        loadingNextPage.value = false
      }
    }
  }

  async function loadDeposit(intent?: 'refresh-all' | 'retry') {
    if (!canQuery() || deposit.pending) return
    const request = {
      controller: new AbortController(),
      fromRefreshAll: intent === 'refresh-all',
      retryError: intent === 'retry' ? deposit.error : null,
    }
    depositRequest = request
    deposit.pending = true
    deposit.error = null
    try {
      const result = await getDeposit(request.controller.signal)
      if (depositRequest !== request) return
      deposit.result = result
      deposit.stale = false
    } catch (cause) {
      if (depositRequest !== request) return
      const error = queryError(cause)
      if (handleAccessError(error)) return
      deposit.error = error
      deposit.stale = deposit.result !== null
    } finally {
      if (depositRequest === request) {
        depositRequest = undefined
        deposit.initialSettled = true
        deposit.pending = false
      }
    }
  }

  function loadNextPage() {
    const page = latestBalance.value
    if (page?.hasMore && page.nextCursor && !balance.stale) return loadBalance(page.nextCursor)
  }

  function retryBalance() {
    return loadBalance(undefined, 'retry')
  }

  async function refreshAll() {
    if (!canQuery() || refreshBlocked.value) return
    if (loadingNextPage.value) {
      balanceRequest?.controller.abort()
      balanceRequest = undefined
      balance.pending = false
      loadingNextPage.value = false
    }
    accessRecovery.value = false
    refreshInterrupted.value = false
    await Promise.all([loadBalance(undefined, 'refresh-all'), loadDeposit('refresh-all')])
  }

  function loadInitial() {
    if (!balance.initialSettled) void loadBalance()
    if (!deposit.initialSettled) void loadDeposit()
  }

  function noteChange() {
    changeVersion++
    needsRefresh.value = true
  }

  async function recheckSession() {
    if (!memberId.value) return
    const generation = ++sessionCheckGeneration
    sessionCheck.value = 'checking'
    if (balanceRequest?.retryError) {
      balance.error = balanceRequest.retryError
      balance.nextPageFailed = balanceRequest.retryNextPageFailed
    }
    if (balanceRequest?.fromRefreshAll) {
      balance.stale = balance.result !== null
      refreshInterrupted.value = true
    }
    if (depositRequest?.retryError) deposit.error = depositRequest.retryError
    if (depositRequest?.fromRefreshAll) {
      deposit.stale = deposit.result !== null
      refreshInterrupted.value = true
    }
    cancelQueries()
    try {
      const confirmed = await auth.refreshAfterPending(() => generation === sessionCheckGeneration)
      if (generation !== sessionCheckGeneration) return
      if (!confirmed) {
        sessionCheck.value = 'failed'
        return
      }
      sessionCheck.value = 'ready'
      if (!accessRecovery.value && !refreshInterrupted.value) loadInitial()
    } catch {
      if (generation === sessionCheckGeneration) sessionCheck.value = 'failed'
    }
  }

  function connectRealtime() {
    watch(memberId, (id, _, onCleanup) => {
      if (!id) return
      const release = sse.listen((message) => {
        if (message.event === 'holding-update' && canQuery()) noteChange()
      })
      onCleanup(release)
    }, { immediate: true, flush: 'sync' })

    watch(() => sse.interruptionVersion, () => {
      if (!isBrowserInterrupted(sse.status)) return
      noteChange()
      void recheckSession()
    }, { immediate: true, flush: 'sync' })
    watch(() => sse.status, (status, previous) => {
      if (status === 'ready' && isBrowserInterrupted(previous)) {
        noteChange()
        void recheckSession()
      }
    }, { flush: 'sync' })
    watch(() => sse.upstreamRecovering, (recovering, previous) => {
      if (recovering || previous) noteChange()
    }, { immediate: true, flush: 'sync' })
  }

  watch(memberId, (id) => {
    reset()
    sessionCheckGeneration++
    sessionCheck.value = 'ready'
    if (id) loadInitial()
  }, { immediate: true, flush: 'sync' })

  onScopeDispose(() => {
    sessionCheckGeneration++
    reset()
  })

  return {
    balance, deposit, latestBalance, loadingNextPage, accessRecovery, loadNextPage, retryBalance, refreshAll, refreshBlocked,
    retryDeposit: () => loadDeposit('retry'), connectRealtime, needsRefresh, refreshInterrupted, notificationsInterrupted,
    sessionCheck, recheckSession,
    canReconnect, reconnect: sse.reconnect,
  }
}
