import { describe, expect, it, vi } from 'vitest'
import type { Time } from 'lightweight-charts'
import { IchimokuCloud } from '../chartPrimitives'

type Draw = (target: unknown) => void

function drawCloud(times: number[], width: number) {
  const cloud = new IchimokuCloud()
  const fill = vi.fn<() => void>()
  const context = { beginPath: () => undefined, moveTo: () => undefined, lineTo: () => undefined, closePath: () => undefined, fill, fillStyle: '' }
  cloud.attached({
    chart: { timeScale: () => ({ timeToCoordinate: (time: Time) => (time as number) * 10 }) },
    series: { priceToCoordinate: (price: number) => price },
    requestUpdate: () => undefined,
    horzScaleBehavior: {},
  } as never)
  cloud.setPoints(times.map(time => ({ time: time as Time, a: 20, b: 10 })))
  const renderer = cloud.paneViews()[0]!.renderer()! as unknown as { drawBackground: Draw }
  renderer.drawBackground({
    useMediaCoordinateSpace: (callback: (scope: { context: typeof context; mediaSize: { width: number; height: number } }) => void) =>
      callback({ context, mediaSize: { width, height: 100 } }),
  })
  return fill.mock.calls.length
}

describe('일목 구름', () => {
  it('화면 밖에 완전히 있는 구간은 그리지 않고 화면에 걸친 구간은 그린다', () => {
    // x = 시간 × 10. 화면 폭 100이면 0~10 시간만 보인다. 구간 [-5,-4]·[-4,-1]·[11,20]·[20,21]은 완전히 밖이다.
    expect(drawCloud([-5, -4, -1, 0, 5, 10, 11, 20, 21], 100)).toBe(4)
  })
})
