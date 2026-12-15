import { defineStore } from 'pinia'
import { ref } from 'vue'
import * as api from '@/api/auth'
import type { ConnectionStatus, Session } from '@/types/auth'

const anonymous: Session = { authenticated: false, memberId: null, kiwoomConnectionStatus: null }

export const useAuthStore = defineStore('auth', () => {
  const session = ref<Session>(anonymous)
  let pending: Promise<Session> | undefined
  let revision = 0

  function apply(next: Session) {
    revision++
    session.value = {
      authenticated: next.authenticated,
      memberId: next.memberId,
      kiwoomConnectionStatus: next.kiwoomConnectionStatus,
    }
  }

  function refresh() {
    if (pending) return pending
    const startingRevision = revision
    pending = api.getSession().then((state) => {
      if (startingRevision === revision) apply(state)
      return session.value
    }).finally(() => { pending = undefined })
    return pending
  }

  async function refreshAfterPending() {
    // 복구 확인은 이미 전송된 세션 요청이 끝난 뒤 시작한다.
    const previous = pending
    if (previous) await previous.catch(() => undefined)
    return refresh()
  }

  async function login(email: string, password: string) {
    const result = await api.login(email, password)
    apply(result)
    return result.showKiwoomOnboarding
  }

  async function logout() {
    await api.logout()
    clear()
  }

  function clear() {
    api.resetCsrf()
    apply(anonymous)
  }

  function updateConnection(status: ConnectionStatus) {
    if (session.value.authenticated) apply({ ...session.value, kiwoomConnectionStatus: status })
  }

  return { session, refresh, refreshAfterPending, login, logout, clear, updateConnection }
})
