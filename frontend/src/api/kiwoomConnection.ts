import { protectedChange } from './auth'
import { http, unwrapResponse } from './http'
import type { ApiResponse } from '@/types/api'
import type { ConnectionDetails, ConnectionRequest } from '@/types/kiwoomConnection'

const endpoint = '/me/kiwoom-connection'
const connectionTimeout = 10_000

export async function getConnection() {
  const { data } = await http.get<ApiResponse<ConnectionDetails>>(endpoint)
  return unwrapResponse(data)
}

export const connect = (keys: ConnectionRequest) =>
  protectedChange<Pick<ConnectionDetails, 'status'>>('put', endpoint, keys, { timeout: connectionTimeout })

export const disconnect = (currentPassword: string) =>
  protectedChange<Pick<ConnectionDetails, 'status'>>('post', endpoint + '/disconnect', { currentPassword })
