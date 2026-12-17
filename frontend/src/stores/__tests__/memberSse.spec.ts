import { createPinia, setActivePinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import { readMemberStream } from '@/api/memberSse'
import { useMemberSseStore } from '../memberSse'

vi.mock('@/api/memberSse')

it('한 스트림을 공유하고 복구 상태와 손상된 프레임을 분리한다', () => {
  setActivePinia(createPinia())
  let emit!: Parameters<typeof readMemberStream>[1]
  let signal!: AbortSignal
  vi.mocked(readMemberStream).mockImplementation((streamSignal, event) => {
    signal = streamSignal
    emit = event
    return new Promise<void>(() => {})
  })
  const sse = useMemberSseStore()
  const first = vi.fn<Parameters<typeof readMemberStream>[1]>()
  const releaseFirst = sse.listen(first)
  emit({ event: 'realtime-status', data: '{"status":"RECOVERING"}' })
  expect(sse.upstreamRecovering).toBe(true)
  const second = vi.fn<Parameters<typeof readMemberStream>[1]>()
  const releaseSecond = sse.listen(second)
  expect(sse.upstreamRecovering).toBe(true)
  expect(readMemberStream).toHaveBeenCalledOnce()
  expect(() => emit({ event: 'realtime-status', data: 'broken' })).not.toThrow()
  expect(sse.upstreamRecovering).toBe(true)
  emit({ event: 'holding-update', data: '{}' })
  expect(second).toHaveBeenCalledWith({ event: 'holding-update', data: '{}' })
  emit({ event: 'realtime-status', data: '{"status":"READY"}' })
  expect(sse.upstreamRecovering).toBe(false)
  emit({ event: 'realtime-status', data: '{"status":"RECOVERING"}' })
  releaseFirst()
  expect(signal.aborted).toBe(false)
  releaseSecond()
  expect(signal.aborted).toBe(true)
  expect(sse.upstreamRecovering).toBe(false)
})
