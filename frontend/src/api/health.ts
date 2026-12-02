import { http } from './http'
import type { ApiResponse } from '@/types/api'

export interface HealthStatus {
  status: string
}

export async function getHealth(): Promise<HealthStatus> {
  const { data: body } = await http.get<ApiResponse<HealthStatus>>('/health')
  if (!body.success || body.data === null) {
    throw new Error(body.error?.message ?? '알 수 없는 오류')
  }
  return body.data
}
