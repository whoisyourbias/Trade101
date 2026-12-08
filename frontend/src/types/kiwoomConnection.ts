import type { ConnectionStatus } from './auth'

export interface ConnectionDetails {
  status: ConnectionStatus
  serverEgressIp: string
}

export interface ConnectionRequest {
  appKey: string
  secretKey: string
  currentPassword: string
}
