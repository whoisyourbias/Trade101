import { createParser, type EventSourceMessage } from 'eventsource-parser'
import { ApiError } from './errors'

export async function readMemberStream(signal: AbortSignal,
  event: (message: EventSourceMessage) => void, activity: () => void, previousEpoch?: string) {
  const search = new URLSearchParams({ stockDetail: 'true' })
  if (previousEpoch) search.set('resume', previousEpoch)
  const response = await fetch(`/api/sse/member?${search}`, {
    signal,
    headers: { Accept: 'text/event-stream' },
  })
  if (!response.ok) {
    const body = await response.json().catch(() => null) as { error?: { code?: string; message?: string } } | null
    throw new ApiError(body?.error?.code ?? 'SSE_ERROR', body?.error?.message ?? '실시간 연결에 실패했습니다.', response.status)
  }
  if (!response.body || !response.headers.get('content-type')?.includes('text/event-stream')) {
    throw new ApiError('SSE_ERROR', '실시간 응답을 확인할 수 없습니다.')
  }
  activity()
  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  const parser = createParser({ onEvent(message) { activity(); event(message) }, onComment: activity })
  try {
    while (!signal.aborted) {
      const { value, done } = await reader.read()
      if (done) return
      parser.feed(decoder.decode(value, { stream: true }))
    }
  } finally {
    reader.releaseLock()
  }
}
