import { describe, expect, it } from 'vitest'
import { createEdgeMonitor } from '../chartPrefetch'

describe('차트 선조회 소진 예측', () => {
  it('첫 세 표본 전에는 두 화면 안에서 우선 요청한다', () => {
    const edge = createEdgeMonitor()
    expect(edge(0, 0, 0, 201, 100, [])).toMatchObject({ urgent: false, lead: 200 })
    expect(edge(1, 0, 0, 200, 100, [10, 20]).urgent).toBe(true)
  })

  it('소비 250ms와 실제 보충 2초를 별도로 만료시키고 양쪽 속도를 분리한다', () => {
    const left = createEdgeMonitor()
    const right = createEdgeMonitor()
    const samples = [70, 90, 100]
    left(0, 0, 1000, 200, 100, samples)
    expect(left(1800, 250, 0, 100, 100, samples).runwayMs).toBe(200)
    expect(right(1800, 250, 0, 100, 100, samples).runwayMs).toBe(100)
    expect(left(2000, 0, 0, 100, 100, samples).urgent).toBe(true)
    expect(left(2050, 0, 0, 100, 100, samples).runwayMs).toBe(Infinity)
  })

  it('최근 20건 p95에 한 프레임을 더하고 네 화면을 넘는 수요도 감지한다', () => {
    const edge = createEdgeMonitor()
    const samples = [...Array(19).fill(100), 1000]
    expect(edge(0, 250, 0, 117, 100, samples).urgent).toBe(false)
    expect(edge(1, 0, 0, 116, 100, samples).urgent).toBe(true)
    expect(edge(2, 1000, 0, 900, 100, samples)).toMatchObject({ urgent: true, lead: 400 })
  })
})
