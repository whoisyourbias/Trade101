import { http } from './http'
import { ApiError } from './errors'
import type { ApiResponse } from '@/types/api'
import type { HealthStatus } from '@/types/health'

export async function getHealth(): Promise<HealthStatus> {
  const { data: body } = await http.get<ApiResponse<HealthStatus>>('/health')
  if (!body.success || body.data === null) {
    throw new ApiError(
      body.error?.code ?? 'UNKNOWN_ERROR',
      body.error?.message ?? '알 수 없는 오류가 발생했습니다.',
    )
  }
  return body.data
}
