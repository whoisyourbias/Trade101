import { ApiError } from './errors'
import { http, unwrapResponse } from './http'
import type { ApiResponse } from '@/types/api'
import type { LoginSession, Session } from '@/types/auth'

type Csrf = { token: string; headerName: string }
type Notice = { message: string }
let csrfRequest: Promise<Csrf> | undefined

function csrf(): Promise<Csrf> {
  csrfRequest ??= http.get<ApiResponse<Csrf>>('/auth/csrf')
    .then(({ data }) => unwrapResponse(data))
    .catch((error: unknown) => {
      resetCsrf()
      throw error
    })
  return csrfRequest
}

export function resetCsrf() {
  csrfRequest = undefined
}

export async function protectedChange<T>(
  method: 'post' | 'put' | 'delete',
  path: string,
  body?: object,
  options?: { timeout?: number; signal?: AbortSignal; headers?: Record<string, string>; onSend?: () => void; expectedStatus?: number },
) {
  const proof = await csrf()
  try {
    const { onSend, headers, expectedStatus, ...requestOptions } = options ?? {}
    const config = { ...requestOptions, headers: { ...headers, [proof.headerName]: proof.token } }
    onSend?.()
    const { data, status } = method === 'delete'
      ? await http.delete<ApiResponse<T>>(path, { ...config, data: body })
      : await http[method]<ApiResponse<T>>(path, body, config)
    if (expectedStatus !== undefined && (status !== expectedStatus || data?.success !== true)) {
      throw new ApiError('UNKNOWN_ERROR', '서버 응답을 확인할 수 없습니다.', status)
    }
    return unwrapResponse(data)
  } catch (error) {
    if (error instanceof ApiError && error.code === 'CSRF_INVALID') {
      resetCsrf()
      await csrf().catch(() => undefined)
    }
    throw error
  }
}

export async function getSession() {
  const { data } = await http.get<ApiResponse<Session>>('/auth/session')
  return unwrapResponse(data)
}

export async function login(email: string, password: string) {
  const result = await protectedChange<LoginSession>('post', '/auth/login', { email, password })
  resetCsrf()
  await csrf().catch(() => undefined)
  return result
}

export async function logout() {
  await protectedChange<{ authenticated: false }>('post', '/auth/logout')
  resetCsrf()
  await csrf().catch(() => undefined)
}

export const requestSignup = (email: string) => protectedChange<Notice>('post', '/auth/signup', { email })
export const resendSignup = (email: string) => protectedChange<Notice>('post', '/auth/email-verification/resend', { email })
export const confirmSignup = (token: string, password: string) =>
  protectedChange<Notice>('post', '/auth/email-verification/confirm', { token, password })
export const requestPasswordReset = (email: string) =>
  protectedChange<Notice>('post', '/auth/password-reset/request', { email })
export const confirmPasswordReset = (token: string, newPassword: string) =>
  protectedChange<Notice>('post', '/auth/password-reset/confirm', { token, newPassword })
