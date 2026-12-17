import { afterEach, expect, it, vi } from 'vitest'
import { AxiosError, type AxiosAdapter } from 'axios'
import { getBalance, getDeposit } from '../account'
import { http } from '../http'

const original = http.defaults.adapter
afterEach(() => { http.defaults.adapter = original })

it('첫 페이지와 예수금의 경로를 구분하고 커서를 한 번 인코딩한다', async () => {
  const data = { queriedAt: '2026-12-13T00:00:00Z' }
  const adapter = vi.fn<AxiosAdapter>(async (config) => ({
    config, status: 200, statusText: 'OK', headers: {}, data: { success: true, data },
  }))
  http.defaults.adapter = adapter
  const signal = new AbortController().signal
  await expect(getBalance(undefined, signal)).resolves.toEqual(data)
  await expect(getBalance('a+b/==%', signal)).resolves.toEqual(data)
  await expect(getDeposit(signal)).resolves.toEqual(data)

  const requests = adapter.mock.calls.map(([config]) => http.getUri(config))
  expect(requests).toEqual([
    '/api/me/account/balance',
    '/api/me/account/balance?cursor=a%2Bb%2F%3D%3D%25',
    '/api/me/account/deposit',
  ])
  expect(adapter.mock.calls.every(([config]) => config.signal === signal)).toBe(true)
})

it('공통 계좌 오류를 전달한다', async () => {
  http.defaults.adapter = async (config) => {
    throw new AxiosError('failed', 'ERR_BAD_REQUEST', config, undefined, {
      config, status: 403, statusText: '', headers: {},
      data: { success: false, data: null, error: { code: 'KIWOOM_CONNECTION_REQUIRED', message: '연결 필요' } },
    })
  }
  await expect(getDeposit()).rejects.toMatchObject({
    name: 'ApiError', status: 403, code: 'KIWOOM_CONNECTION_REQUIRED',
  })
})
