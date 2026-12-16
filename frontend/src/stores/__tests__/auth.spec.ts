import { createPinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import * as api from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import type { Session } from '@/types/auth'

vi.mock('@/api/auth')

const connected: Session = { authenticated: true, memberId: '1', kiwoomConnectionStatus: 'CONNECTED' }
const anonymous: Session = { authenticated: false, memberId: null, kiwoomConnectionStatus: null }
const disconnected: Session = { ...connected, kiwoomConnectionStatus: 'DISCONNECTED' }

function deferredSession() {
  let resolve!: (value: Session) => void
  const promise = new Promise<Session>((accept) => { resolve = accept })
  return { promise, resolve }
}

function setup() {
  const auth = useAuthStore(createPinia())
  auth.session = connected
  return auth
}

beforeEach(() => vi.resetAllMocks())

it('재확인 전에 시작한 조회를 공유 세션에 적용하지 않는다', async () => {
  const auth = setup()
  const old = deferredSession()
  vi.mocked(api.getSession).mockReturnValueOnce(old.promise).mockResolvedValueOnce(connected)
  const previous = auth.refresh()
  const current = auth.refreshAfterPending()

  old.resolve(anonymous)
  expect(await previous).toEqual(connected)
  expect(await current).toEqual(connected)
  expect(api.getSession).toHaveBeenCalledTimes(2)
})

it.each([
  { change: 'login', session: { ...connected, memberId: '2' } },
  { change: 'logout', session: anonymous },
  { change: 'connection', session: disconnected },
] as const)('대기 중 $change으로 반영한 세션을 사용한다', async ({ change, session }) => {
  const auth = setup()
  const old = deferredSession()
  vi.mocked(api.getSession).mockReturnValueOnce(old.promise).mockResolvedValueOnce(connected)
  const previous = auth.refresh()
  const current = auth.refreshAfterPending()

  switch (change) {
    case 'login':
      vi.mocked(api.login).mockResolvedValue({ ...session, showKiwoomOnboarding: false })
      await auth.login('test@example.test', 'password')
      break
    case 'logout':
      await auth.logout()
      break
    case 'connection':
      auth.updateConnection('DISCONNECTED')
      break
  }
  old.resolve(connected)
  await previous
  expect(await current).toEqual(session)
  expect(auth.session).toEqual(session)
  expect(api.getSession).toHaveBeenCalledOnce()
})

it('다음 재확인이 시작되면 진행 중이던 확인을 적용하지 않는다', async () => {
  const auth = setup()
  const delayed = deferredSession()
  vi.mocked(api.getSession).mockReturnValueOnce(delayed.promise).mockResolvedValueOnce(connected)
  const previous = auth.refreshAfterPending()
  const latest = auth.refreshAfterPending()

  delayed.resolve(disconnected)
  expect(await previous).toEqual(connected)
  expect(await latest).toEqual(connected)
  expect(api.getSession).toHaveBeenCalledTimes(2)
})
