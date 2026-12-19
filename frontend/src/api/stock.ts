import { http, unwrapResponse } from './http'
import { ApiError } from './errors'
import type { ApiResponse } from '@/types/api'
import type { PopularStockSnapshot, StockSearchResult } from '@/types/stock'

export async function getPopularStocks(signal?: AbortSignal): Promise<PopularStockSnapshot> {
  const { data: body } = await http.get<ApiResponse<PopularStockSnapshot>>('/stocks/popular', {
    signal,
  })
  if (!body.success || body.data === null) {
    throw new ApiError(
      body.error?.code ?? 'UNKNOWN_ERROR',
      body.error?.message ?? '알 수 없는 오류가 발생했습니다.',
    )
  }
  return body.data
}

export async function searchStocks(query: string, signal?: AbortSignal): Promise<StockSearchResult> {
  const { data: body } = await http.get<ApiResponse<StockSearchResult>>('/stocks/search', {
    params: { q: query },
    signal,
  })
  return unwrapResponse(body)
}
