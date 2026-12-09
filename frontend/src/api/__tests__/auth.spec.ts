import { afterEach, describe, expect, it, vi } from 'vitest'
import { http } from '../http'
import { requestSignup, resetCsrf } from '../auth'
import { ApiError } from '../errors'
import { connect } from '../kiwoomConnection'

afterEach(() => {
  resetCsrf()
  vi.restoreAllMocks()
})

describe('인증 변경 요청', () => {
  it('보안 확인 실패 시 토큰을 갱신하고 원래 요청은 재전송하지 않는다', async () => {
    const get = vi.spyOn(http, 'get').mockResolvedValue({ data: { success: true, data: { token: 'csrf', headerName: 'X-CSRF-TOKEN' } } })
    const post = vi.spyOn(http, 'post').mockRejectedValue(new ApiError('CSRF_INVALID', '다시 제출해 주세요', 403))

    await expect(requestSignup('member@example.test')).rejects.toMatchObject({ code: 'CSRF_INVALID' })

    expect(get).toHaveBeenCalledTimes(2)
    expect(post).toHaveBeenCalledExactlyOnceWith('/auth/signup', { email: 'member@example.test' }, {
      headers: { 'X-CSRF-TOKEN': 'csrf' },
    })
  })
  it('키움 등록 PUT에만 검증과 저장에 필요한 기한을 적용한다', async () => {
    const get = vi.spyOn(http, 'get').mockResolvedValue({ data: { success: true, data: { token: 'csrf', headerName: 'X-CSRF-TOKEN' } } })
    const put = vi.spyOn(http, 'put').mockResolvedValue({ data: { success: true, data: { status: 'CONNECTED' } } })
    const input = { appKey: 'test-app', secretKey: 'test-secret', currentPassword: 'test password' }

    await expect(connect(input)).resolves.toEqual({ status: 'CONNECTED' })

    expect(get).toHaveBeenCalledExactlyOnceWith('/auth/csrf')
    expect(put).toHaveBeenCalledExactlyOnceWith('/me/kiwoom-connection', input, {
      timeout: 10_000,
      headers: { 'X-CSRF-TOKEN': 'csrf' },
    })
  })
})
