import axios, { AxiosError } from 'axios'
import { ApiError } from './errors'
import type { ApiResponse } from '@/types/api'

export const http = axios.create({
  baseURL: '/api',
  timeout: 5000,
})

export function unwrapResponse<T>(response: ApiResponse<T>): T {
  if (response.success && response.data !== null) return response.data
  throw new ApiError(response.error?.code ?? 'UNKNOWN_ERROR',
    response.error?.message ?? '서버 응답을 확인할 수 없습니다.')
}

function isApiErrorBody(
  data: unknown,
): data is ApiResponse<unknown> & { error: { code: string; message: string } } {
  if (typeof data !== 'object' || data === null) return false
  const error = (data as { error?: unknown }).error
  return (
    typeof error === 'object' &&
    error !== null &&
    typeof (error as { code?: unknown }).code === 'string'
  )
}

http.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    if (error instanceof AxiosError) {
      if (!error.response) {
        return Promise.reject(new ApiError('NETWORK_ERROR', '서버에 연결할 수 없습니다.'))
      }
      const { data, status } = error.response
      if (isApiErrorBody(data)) {
        return Promise.reject(new ApiError(data.error.code, data.error.message, status))
      }
      return Promise.reject(
        new ApiError('UNKNOWN_ERROR', '알 수 없는 오류가 발생했습니다.', status),
      )
    }
    return Promise.reject(new ApiError('UNKNOWN_ERROR', '알 수 없는 오류가 발생했습니다.'))
  },
)
