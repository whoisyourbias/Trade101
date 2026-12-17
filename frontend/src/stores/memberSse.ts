import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { EventSourceMessage } from 'eventsource-parser'
import { getSession } from '@/api/auth'
import { ApiError } from '@/api/errors'
import { readMemberStream } from '@/api/memberSse'

type Listener = (message: EventSourceMessage) => void
const resumeKey = 'trade101.member-stock-stream'
const streamId = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i

function storedEpoch() {
  try {
    const epoch = sessionStorage.getItem(resumeKey)
    return epoch && streamId.test(epoch) ? epoch : undefined
  } catch {
    return undefined
  }
}

function rememberEpoch(epoch?: string) {
  try {
    if (epoch && streamId.test(epoch)) sessionStorage.setItem(resumeKey, epoch)
    else sessionStorage.removeItem(resumeKey)
  } catch {
    // 탭 저장소가 제한되면 같은 페이지 안의 재연결은 메모리 식별자를 사용한다.
  }
}

function readStatusFrame(data: string) {
  try {
    const payload: unknown = JSON.parse(data)
    if (payload && typeof payload === 'object') {
      return payload as { streamEpoch?: unknown; status?: unknown }
    }
  } catch {
    return undefined
  }
}

export const useMemberSseStore = defineStore('memberSse', () => {
  const status = ref<'idle' | 'connecting' | 'ready' | 'interrupted' | 'denied' | 'occupied'>('idle')
  const upstreamRecovering = ref(false)
  const interruptionVersion = ref(0)
  const epoch = ref<string | null>(null)
  const listeners = new Set<Listener>()
  let controller: AbortController | undefined
  let timer: ReturnType<typeof setTimeout> | undefined
  let watchdog: ReturnType<typeof setTimeout> | undefined
  let failures = 0
  let conflicts = 0
  let generation = 0
  let previousEpoch = storedEpoch()

  function stop() {
    generation++
    controller?.abort()
    controller = undefined
    clearTimeout(timer)
    timer = undefined
    clearTimeout(watchdog)
    epoch.value = null
    upstreamRecovering.value = false
  }

  function connect() {
    if (!listeners.size || controller) return
    timer = undefined
    const run = new AbortController()
    controller = run
    if (status.value === 'idle') status.value = 'connecting'
    const activity = () => {
      clearTimeout(watchdog)
      watchdog = setTimeout(() => {
        if (controller === run) run.abort()
      }, 45_000)
    }
    void readMemberStream(run.signal, (message) => {
      if (controller !== run) return
      if (message.event === 'stock-detail-stream' || message.event === 'realtime-status') {
        const data = readStatusFrame(message.data)
        if (!data) return
        if (message.event === 'stock-detail-stream') {
          if (typeof data.streamEpoch !== 'string' || !data.streamEpoch) return
          previousEpoch = data.streamEpoch
          rememberEpoch(previousEpoch)
          epoch.value = previousEpoch
          status.value = 'ready'
          conflicts = 0
        } else if (data.status === 'RECOVERING' || data.status === 'READY') {
          upstreamRecovering.value = data.status === 'RECOVERING'
        }
      }
      if (message.event === 'stock-detail-sync') failures = 0
      listeners.forEach(listener => listener(message))
    }, activity, previousEpoch).then(() => lost(run)).catch(error => lost(run, error))
    activity()
  }

  function markInterrupted(nextStatus: 'interrupted' | 'denied' = 'interrupted') {
    status.value = nextStatus
    interruptionVersion.value++
  }

  async function lost(run: AbortController, error?: unknown) {
    if (controller !== run) return
    stop()
    if (!listeners.size) return
    if (error instanceof ApiError && error.status === 401) {
      previousEpoch = undefined
      rememberEpoch()
      markInterrupted('denied')
      return
    }
    const recoverEpoch = generation
    markInterrupted()
    const session = await getSession().catch(() => null)
    if (recoverEpoch !== generation || !listeners.size) return
    if (session && (!session.authenticated || session.kiwoomConnectionStatus !== 'CONNECTED')) {
      previousEpoch = undefined
      rememberEpoch()
      markInterrupted('denied')
      return
    }
    if (error instanceof ApiError && error.code === 'SSE_CONNECTION_EXISTS' && ++conflicts > 2) {
      status.value = 'occupied'
      return
    }
    const delay = Math.min(30_000, 1000 * 2 ** failures++)
    timer = setTimeout(connect, delay * (0.5 + Math.random() * 0.5))
  }

  function listen(listener: Listener) {
    listeners.add(listener)
    if (listeners.size === 1) connect()
    return () => {
      listeners.delete(listener)
      if (!listeners.size) {
        stop()
        status.value = 'idle'
        failures = 0
        conflicts = 0
      }
    }
  }

  function reconnect() {
    stop()
    failures = 0
    conflicts = 0
    markInterrupted()
    connect()
  }

  function recover() {
    if (controller) void lost(controller)
  }

  return { status, epoch, upstreamRecovering, interruptionVersion, listen, reconnect, recover }
})
