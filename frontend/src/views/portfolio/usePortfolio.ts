import { computed, onScopeDispose, reactive, shallowRef, watch } from 'vue'
import { getBalance, getDeposit } from '@/api/account'
import { ApiError } from '@/api/errors'
import { useAuthStore } from '@/stores/auth'
import type { BalancePage, Deposit } from '@/types/account'

function queryState<T>() {
  return { result: null as T | null, pending: false, error: null as ApiError | null, stale: false }
}

function queryError(error: unknown) {
  return error instanceof ApiError ? error : new ApiError('UNKNOWN_ERROR', '계좌 조회에 실패했습니다.')
}

export function usePortfolio() {
  const auth = useAuthStore()
  const memberId = computed(() =>
    auth.session.authenticated && auth.session.kiwoomConnectionStatus === 'CONNECTED'
      ? auth.session.memberId : null,
  )
  const balance = reactive(queryState<BalancePage[]>())
  const deposit = reactive(queryState<Deposit>())
  const latestBalance = computed(() => balance.result?.at(-1))
  const accessError = shallowRef<ApiError | null>(null)
  let balanceRequest: AbortController | undefined
  let depositRequest: AbortController | undefined

  function cancelQueries() {
    balanceRequest?.abort()
    depositRequest?.abort()
    balanceRequest = undefined
    depositRequest = undefined
    balance.pending = false
    deposit.pending = false
  }

  function reset() {
    cancelQueries()
    Object.assign(balance, queryState<BalancePage[]>())
    Object.assign(deposit, queryState<Deposit>())
    accessError.value = null
  }

  function canQuery() {
    return !!memberId.value && !accessError.value
  }

  function handleAccessError(error: ApiError) {
    if (error.status !== 401 && error.code !== 'KIWOOM_CONNECTION_REQUIRED') return false
    reset()
    accessError.value = error
    return true
  }

  async function loadBalance(cursor?: string) {
    if (!canQuery() || balance.pending) return
    const request = new AbortController()
    balanceRequest = request
    balance.pending = true
    balance.error = null
    try {
      const page = await getBalance(cursor, request.signal)
      if (balanceRequest !== request) return
      balance.result = cursor === undefined ? [page] : [...(balance.result ?? []), page]
      balance.stale = false
    } catch (cause) {
      if (balanceRequest !== request) return
      const error = queryError(cause)
      if (handleAccessError(error)) return
      balance.error = error
      if (cursor === undefined) balance.stale = balance.result !== null
    } finally {
      if (balanceRequest === request) {
        balanceRequest = undefined
        balance.pending = false
      }
    }
  }

  async function loadDeposit() {
    if (!canQuery() || deposit.pending) return
    const request = new AbortController()
    depositRequest = request
    deposit.pending = true
    deposit.error = null
    try {
      const result = await getDeposit(request.signal)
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
        deposit.pending = false
      }
    }
  }

  function loadNextPage() {
    const page = latestBalance.value
    if (page?.hasMore && page.nextCursor && !balance.stale) return loadBalance(page.nextCursor)
  }

  watch(memberId, (id) => {
    reset()
    if (id) {
      void loadBalance()
      void loadDeposit()
    }
  }, { immediate: true, flush: 'sync' })

  onScopeDispose(reset)

  return { balance, deposit, latestBalance, accessError, loadNextPage }
}
