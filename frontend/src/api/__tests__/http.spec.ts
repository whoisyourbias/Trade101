import { describe, it, expect, afterEach } from 'vitest'
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from 'axios'
import { http } from '../http'
import { ApiError } from '../errors'

const originalAdapter = http.defaults.adapter

function failWith(status: number | null, data?: unknown): AxiosAdapter {
  return (config) =>
    Promise.reject(
      new AxiosError(
        'failed',
        status === null ? 'ERR_NETWORK' : 'ERR_BAD_REQUEST',
        config as InternalAxiosRequestConfig,
        null,
        status === null
          ? undefined
          : {
              status,
              statusText: '',
              headers: {},
              config: config as InternalAxiosRequestConfig,
              data,
            },
      ),
    )
}

describe('http interceptor', () => {
  afterEach(() => {
    http.defaults.adapter = originalAdapter
  })

  it('maps ApiResponse error body to ApiError', async () => {
    http.defaults.adapter = failWith(400, {
      success: false,
      data: null,
      error: { code: 'INVALID_INPUT', message: 'name: 필수' },
    })
    const error = await http.get('/x').catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ code: 'INVALID_INPUT', message: 'name: 필수', status: 400 })
  })

  it('maps missing response to NETWORK_ERROR', async () => {
    http.defaults.adapter = failWith(null)
    const error = await http.get('/x').catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ code: 'NETWORK_ERROR', message: '서버에 연결할 수 없습니다.' })
  })

  it('maps non-ApiResponse body to UNKNOWN_ERROR', async () => {
    http.defaults.adapter = failWith(502, '<html>Bad Gateway</html>')
    const error = await http.get('/x').catch((e: unknown) => e)
    expect(error).toMatchObject({ code: 'UNKNOWN_ERROR', status: 502 })
  })
})
