export type ConnectionStatus = 'CONNECTED' | 'DISCONNECTED'

export interface Session {
  authenticated: boolean
  memberId: string | null
  kiwoomConnectionStatus: ConnectionStatus | null
}

export interface LoginSession extends Session {
  showKiwoomOnboarding: boolean
}
