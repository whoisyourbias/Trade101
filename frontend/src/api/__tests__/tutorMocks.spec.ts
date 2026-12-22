import { afterEach, expect, it } from 'vitest'
import { http } from '../http'
import { enabledMocks, installTutorMocks } from '../tutorMocks'
import { generateReport, getLatestReport } from '../tutor'

const original = http.defaults.adapter
afterEach(() => { http.defaults.adapter = original })

it('켠 이름만 모의 응답으로 쓴다', () => {
  expect(enabledMocks(' unknown , report')).toEqual(['report'])
  expect(enabledMocks(undefined)).toEqual([])
})

it('리포트 모의 응답이 화면 계약 형식으로 돌아온다', async () => {
  http.defaults.adapter = async (config) => ({ data: { success: true, data: { token: 't', headerName: 'X-CSRF-TOKEN' } }, status: 200, statusText: 'OK', headers: {}, config })
  installTutorMocks('report')
  await expect(getLatestReport()).resolves.toBeNull()
  const report = await generateReport()
  expect(report.sections.length).toBeGreaterThan(0)
}, 10_000)
