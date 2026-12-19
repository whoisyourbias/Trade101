import type {
  IPrimitivePaneRenderer, IPrimitivePaneView, ISeriesPrimitive, SeriesAttachedParameter, Time,
} from 'lightweight-charts'
import type { VolumeProfile } from '@/utils/indicatorFormulas'

type Target = Parameters<IPrimitivePaneRenderer['draw']>[0]
type Attached = SeriesAttachedParameter<Time>

export type CloudPoint = { time: Time; a: number; b: number }

// 일목 구름: 두 선행스팬 사이를 채운다. 스팬1이 위면 상승(빨강), 아래면 하락(파랑) 구름이다.
export class IchimokuCloud implements ISeriesPrimitive<Time> {
  private attachedTo: Attached | undefined
  private points: CloudPoint[] = []
  private readonly view: IPrimitivePaneView = {
    zOrder: () => 'bottom',
    renderer: () => ({ draw: () => undefined, drawBackground: (target: Target) => this.draw(target) }),
  }

  attached(parameter: Attached) {
    this.attachedTo = parameter
  }

  detached() {
    this.attachedTo = undefined
  }

  paneViews() {
    return [this.view]
  }

  setPoints(points: CloudPoint[]) {
    this.points = points
    this.attachedTo?.requestUpdate()
  }

  private draw(target: Target) {
    const attached = this.attachedTo
    if (!attached || this.points.length < 2) return
    const scale = attached.chart.timeScale()
    const coordinates = this.points.flatMap(point => {
      const x = scale.timeToCoordinate(point.time)
      const a = attached.series.priceToCoordinate(point.a)
      const b = attached.series.priceToCoordinate(point.b)
      return x === null || a === null || b === null ? [] : [{ x, a, b, rising: point.a >= point.b }]
    })
    target.useMediaCoordinateSpace(({ context, mediaSize }) => {
      for (let index = 1; index < coordinates.length; index++) {
        const left = coordinates[index - 1]!
        const right = coordinates[index]!
        // 8,192봉까지 쌓여도 화면에 걸친 구간만 칠한다.
        if (right.x < 0 || left.x > mediaSize.width) continue
        // 두 선이 교차하면 교차점에서 나눠 각 쪽을 제 색으로 칠한다.
        if (left.rising !== right.rising) {
          const ratio = (left.a - left.b) / ((left.a - left.b) - (right.a - right.b))
          const cross = { x: left.x + (right.x - left.x) * ratio, y: left.a + (right.a - left.a) * ratio }
          fill(context, [[left.x, left.a], [cross.x, cross.y], [left.x, left.b]], left.rising)
          fill(context, [[cross.x, cross.y], [right.x, right.a], [right.x, right.b]], right.rising)
        } else {
          fill(context, [[left.x, left.a], [right.x, right.a], [right.x, right.b], [left.x, left.b]], left.rising)
        }
      }
    })
  }
}

function fill(context: CanvasRenderingContext2D, corners: [number, number][], rising: boolean) {
  context.beginPath()
  corners.forEach(([x, y], index) => index ? context.lineTo(x, y) : context.moveTo(x, y))
  context.closePath()
  context.fillStyle = rising ? 'rgba(224, 50, 80, 0.12)' : 'rgba(36, 107, 234, 0.12)'
  context.fill()
}

// 매물대: 보이는 구간의 가격대별 거래량을 가격축 쪽에서 왼쪽으로 뻗는 가로 막대로 그린다.
export class VolumeProfileBars implements ISeriesPrimitive<Time> {
  private attachedTo: Attached | undefined
  private profile: VolumeProfile | null = null
  private readonly view: IPrimitivePaneView = {
    zOrder: () => 'bottom',
    renderer: () => ({ draw: () => undefined, drawBackground: (target: Target) => this.draw(target) }),
  }

  attached(parameter: Attached) {
    this.attachedTo = parameter
  }

  detached() {
    this.attachedTo = undefined
  }

  paneViews() {
    return [this.view]
  }

  setProfile(profile: VolumeProfile | null) {
    this.profile = profile
    this.attachedTo?.requestUpdate()
  }

  private draw(target: Target) {
    const attached = this.attachedTo
    const profile = this.profile
    if (!attached || !profile) return
    const largest = Math.max(...profile.buckets.map(bucket => bucket.volume))
    if (!largest) return
    target.useMediaCoordinateSpace(({ context, mediaSize }) => {
      const maxWidth = mediaSize.width * 0.25
      context.fillStyle = 'rgba(98, 104, 126, 0.25)'
      for (const bucket of profile.buckets) {
        const top = attached.series.priceToCoordinate(bucket.to)
        const bottom = attached.series.priceToCoordinate(bucket.from)
        if (top === null || bottom === null || !bucket.volume) continue
        const width = maxWidth * bucket.volume / largest
        const height = Math.max(1, Math.abs(bottom - top) - 1)
        context.fillRect(mediaSize.width - width, Math.min(top, bottom), width, height)
      }
    })
  }
}
