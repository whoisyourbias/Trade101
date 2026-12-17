import type { BalancePage, Deposit } from '@/types/account'
import type { ApiResponse } from '@/types/api'
import { http, unwrapResponse } from './http'

export async function getBalance(cursor?: string, signal?: AbortSignal) {
  const params = cursor === undefined ? undefined : new URLSearchParams({ cursor })
  const { data } = await http.get<ApiResponse<BalancePage>>('/me/account/balance', { params, signal })
  return unwrapResponse(data)
}

export async function getDeposit(signal?: AbortSignal) {
  const { data } = await http.get<ApiResponse<Deposit>>('/me/account/deposit', { signal })
  return unwrapResponse(data)
}
