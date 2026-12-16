import { defineStore } from 'pinia'
import { ref } from 'vue'
import * as api from '@/api/auth'
import type { ConnectionStatus, Session } from '@/types/auth'

const anonymous: Session = { authenticated: false, memberId: null, kiwoomConnectionStatus: null }

export const useAuthStore = defineStore('auth', () => {
  const session = ref<Session>(anonymous)
  let pending: Promise<Session | undefined> | undefined
  let revision = 0
  let refreshGeneration = 0

  function apply(next: Session) {
    revision++
    session.value = {
      authenticated: next.authenticated,
      memberId: next.memberId,
      kiwoomConnectionStatus: next.kiwoomConnectionStatus,
    }
  }

  function requestSession(previous?: Promise<Session | undefined>, isCurrent = () => true) {
    const startingRevision = revision
    const generation = ++refreshGeneration
    const isLatest = () => generation === refreshGeneration && isCurrent()

    const request = (async () => {
      // 이전 조회의 반영 권한은 즉시 없애고, 전송은 해당 요청이 끝날 때까지 기다린다.
      if (previous) await previous.catch(() => undefined)
      if (!isLatest()) return undefined
      if (startingRevision !== revision) return session.value

      try {
        const state = await api.getSession()
        if (!isLatest()) return undefined
        if (startingRevision === revision) apply(state)
        return session.value
      } catch (error) {
        if (!isLatest()) return undefined
        if (startingRevision === revision) throw error
        return session.value
      }
    })().finally(() => {
      if (pending === request) pending = undefined
    })
    pending = request
    return request
  }

  async function refresh() {
    return (await (pending ?? requestSession())) ?? session.value
  }

  async function refreshAfterPending(isCurrent?: () => boolean) {
    return (await requestSession(pending, isCurrent)) ?? session.value
  }

  async function refreshForNavigation() {
    let request = pending ?? requestSession()
    // 보호 경로는 무효화된 조회가 남긴 세션으로 접근 여부를 판단하지 않는다.
    while (true) {
      const confirmed = await request
      if (pending && pending !== request) request = pending
      else if (confirmed) return session.value
      else request = requestSession()
    }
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

  return { session, refresh, refreshAfterPending, refreshForNavigation, login, logout, clear, updateConnection }
})
