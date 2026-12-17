<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  CandlestickSeries, createChart, HistogramSeries, LineSeries, LineStyle,
  type BusinessDay, type IChartApi, type ISeriesApi, type Time, type UTCTimestamp,
} from 'lightweight-charts'
import { createEdgeMonitor } from './chartPrefetch'
import ChartIndicatorLegend from './ChartIndicatorLegend.vue'
import { IchimokuCloud, VolumeProfileBars, type CloudPoint } from './chartPrimitives'
import type { Bar, ChartMode, IndicatorSettings, Interval } from '@/types/stockDetail'
import {
  futureTimes, indicatorLegend, indicatorLines, indicatorPanelHeight, lineValueAt, panelOrder, toIndicatorBars,
  type IndicatorLegendEntry, type IndicatorLine, type IndicatorPane,
} from '@/utils/chartIndicators'
import { volumeProfile } from '@/utils/indicatorFormulas'

const props = defineProps<{ bars: Bar[]; mode: ChartMode; fitRevision?: number; historyState?: string; unverifiedRanges?: { from: string; through: string }[]
  indicators?: IndicatorSettings; contextBars?: readonly Bar[]; interval?: Interval }>()
const emit = defineEmits<{
  requestHistory: []
  cancelHistoryDemand: []
  visibleStart: [time: string | undefined, through: string | undefined,
    target?: { from: string; through: string }]
  returnLatest: []
}>()
const canvas = ref<HTMLDivElement>()
const active = ref<string>()
function chartTime(bar: Bar): Time {
  return bar.time ? (Date.parse(bar.time) / 1000) as UTCTimestamp : bar.startDate
}
function key(bar: Bar) { return String(chartTime(bar)) }
// Only confirmed no-trade intervals may collapse between consecutive trades.
const continuous = computed(() => {
  const bars = props.bars
  const ranges = props.unverifiedRanges
  if (!ranges?.length || !bars[0]?.time) return bars
  const gaps = ranges.map(range => ({ from: Date.parse(range.from), through: Date.parse(range.through) }))
  for (let i = bars.length - 1; i > 0; i--) {
    const left = Date.parse(bars[i - 1]!.time!) + 1000
    const right = Date.parse(bars[i]!.time!)
    if (left < right && gaps.some(gap => gap.from < right && gap.through > left)) return bars.slice(i)
  }
  return bars
})
const atGap = computed(() => continuous.value.length < props.bars.length)
const selectedIndex = computed(() => {
  const bars = continuous.value
  const time = active.value
  if (time && bars.length) {
    const index = indexOfTime(bars[0]?.time ? Number(time) as UTCTimestamp : time)
    const candidate = bars[index]
    if (candidate && key(candidate) === time) return index
  }
  return bars.length - 1
})
const selected = computed(() => continuous.value[selectedIndex.value])
// 표시 첫 봉 앞의 계산용 봉은 지표 입력에만 쓰고 차트에는 그리지 않는다.
const leadingBars = computed(() => {
  const first = continuous.value[0]
  if (!first || atGap.value || !props.contextBars?.length) return []
  const firstKey = first.time ?? first.startDate
  return props.contextBars.filter(bar => (bar.time ?? bar.startDate) < firstKey)
})
const lines = computed(() => props.indicators
  ? indicatorLines(toIndicatorBars([...leadingBars.value, ...continuous.value]), props.indicators, props.interval ?? 'DAY') : [])
const showProfile = computed(() => !!props.indicators?.volumeProfile)
const profileLegend: IndicatorLegendEntry = { group: '매물대', color: 'rgba(98, 104, 126, 0.6)', items: [], note: '보이는 구간 기준' }
const legend = computed(() => {
  const entries = indicatorLegend(lines.value, leadingBars.value.length + selectedIndex.value)
  return showProfile.value ? [...entries, profileLegend] : entries
})
// 매물대는 봉별 값이 없어 봉 상세에는 넣지 않는다.
const barLegend = computed(() => legend.value.filter(entry => !entry.note))
const panels = computed(() => panelOrder.filter(pane => lines.value.some(line => line.pane === pane)))
// 일목 선행스팬을 그릴 마지막 봉 뒤 미래 위치.
const future = computed(() => {
  // 값이 없는 미래 위치는 시간축을 늘리지 못해 오른쪽 끝 고정이 화면을 밀어낸다. 마지막 봉에서 계산된 선행스팬이 있을 때만 붙인다.
  const end = leadingBars.value.length + continuous.value.length - 1
  const span = Math.max(0, ...lines.value.map(line => line.shift && line.shift > 0 && line.values[end] != null ? line.shift : 0))
  const last = continuous.value[continuous.value.length - 1]
  return span && last ? futureTimes(chartTime(last) as string | number, props.interval ?? 'DAY', span) as Time[] : []
})
function chartBaseHeight() {
  return Math.round(Math.min(510, Math.max(320, window.innerHeight * 0.43)))
}
const baseHeight = ref(chartBaseHeight())
const chartHeight = computed(() => baseHeight.value + panels.value.length * indicatorPanelHeight)
const koreanTime = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Seoul' })
const koreanClock = new Intl.DateTimeFormat('ko-KR', { timeStyle: 'medium', timeZone: 'Asia/Seoul' })
const number = new Intl.NumberFormat('ko-KR')
let chart: IChartApi | undefined
let candles: ISeriesApi<'Candlestick'> | undefined
let line: ISeriesApi<'Line'> | undefined
let volume: ISeriesApi<'Histogram'> | undefined
type IndicatorSeries = { pane: IndicatorPane; series: ISeriesApi<'Line'> | ISeriesApi<'Histogram'> }
const indicatorSeries = new Map<string, IndicatorSeries>()
const cloud = new IchimokuCloud()
let cloudHost: ISeriesApi<'Line'> | ISeriesApi<'Histogram'> | undefined
const profileBars = new VolumeProfileBars()
let profileHost: ISeriesApi<'Candlestick'> | ISeriesApi<'Line'> | undefined
let profileFrame: number | undefined
// 마지막으로 화면에 붙인 미래 위치 수. 일목을 켜고 끌 때 오른쪽 끝을 다시 맞출지 판단한다.
let shownFuture = 0
let rangeStart: string | undefined
let applying = false
const followingLatest = ref(true)
let displayed: Bar[] = []
let windowStart = 0
let frame: number | undefined
let pointerX: number | undefined
let pinchDistance: number | undefined
const wheelBurstGapMs = 80
const minimumBarSpacing = 4

function maxZoomWidth(plotWidth: number) {
  return Math.max(1, Math.floor(plotWidth / minimumBarSpacing) - 1)
}
type ZoomInput = { gesture: 'wheel' | 'pinch'; at: number; direction: number }
type ViewportGoal =
  | (ZoomInput & { kind: 'zoom'; anchor: Time; fraction: number; width: number })
  | { kind: 'pan'; anchor: Time; offset: number; distance: number; width: number }
let viewportGoal: ViewportGoal | undefined
// The library applies a logical range on its next draw. Inputs received
// before that draw must accumulate against the requested coordinates.
let pendingRange: { from: number; to: number } | undefined
let drag: Extract<ViewportGoal, { kind: 'pan' }> | undefined

function scaleAround(clientX: number, factor: number, gesture: ZoomInput['gesture'], at: number) {
  const scale = chart?.timeScale()
  const range = pendingRange ?? scale?.getVisibleLogicalRange()
  const element = canvas.value
  if (!scale || !range || !element || displayed.length < 2) return false
  const plotWidth = Math.max(1, scale.width())
  const fraction = Math.max(0, Math.min(1, (clientX - element.getBoundingClientRect().left) / plotWidth))
  const position = Math.max(0, Math.min(displayed.length - 1, Math.floor(range.from + fraction * (range.to - range.from + 1))))
  const direction = Math.sign(factor - 1)
  const queued = viewportGoal?.kind === 'zoom' ? viewportGoal : undefined
  const previous = queued?.gesture === gesture && (gesture === 'pinch'
    || (at - queued.at < wheelBurstGapMs && direction === queued.direction)) ? queued : undefined
  const anchor = previous?.anchor ?? chartTime(displayed[position]!)
  const width = (previous?.width ?? (range.to - range.from)) * factor
  viewportGoal = { kind: 'zoom', anchor, fraction: previous?.fraction ?? fraction,
    width: Math.max(1, Math.min(maxZoomWidth(plotWidth), width)), gesture, at, direction }
  drag = undefined
  // The chart already holds the full target. Avoid copying and comparing the
  // buffered series on every wheel event, especially during rapid reversals.
  const from = zoomStart(position, fraction, viewportGoal.width)
  const to = from + viewportGoal.width
  if (!previous && from >= 0 && to <= displayed.length - 1 + futureSpan()) {
    viewportGoal = undefined
    followingLatest.value = to + windowStart >= continuous.value.length - 1
    pendingRange = { from, to }
    scale.setVisibleLogicalRange(pendingRange)
  } else {
    render()
  }
  return true
}

function zoomOutOrIn(event: WheelEvent) {
  if (!event.deltaY) return
  const plotWidth = chart?.timeScale().width() ?? 1
  const wheelDistance = event.deltaY * (event.deltaMode === 1 ? 16 : event.deltaMode === 2 ? plotWidth : 1)
  const factor = Math.exp(Math.max(-0.25, Math.min(0.25, wheelDistance / 600)))
  if (scaleAround(event.clientX, factor, 'wheel', event.timeStamp) && event.cancelable) event.preventDefault()
}

function pinch(event: TouchEvent) {
  const first = event.touches[0]
  const second = event.touches[1]
  if (!first || !second || event.touches.length !== 2) {
    pinchDistance = undefined
    return
  }
  const distance = Math.hypot(first.clientX - second.clientX, first.clientY - second.clientY)
  const previous = pinchDistance
  pinchDistance = distance
  if (!previous) {
    finishDrag()
    return
  }
  if (!distance || distance === previous) return
  if (scaleAround((first.clientX + second.clientX) / 2, previous / distance, 'pinch', event.timeStamp) && event.cancelable) {
    event.preventDefault()
  }
}

function startDrag(event: PointerEvent) {
  if (event.isPrimary === false) return
  pointerX = event.clientX
  drag = undefined
  canvas.value?.setPointerCapture?.(event.pointerId)
}

function finishDrag() {
  pointerX = undefined
  drag = undefined
}

function indexOfTime(time: Time): number {
  let from = 0
  let to = continuous.value.length
  while (from < to) {
    const middle = (from + to) >>> 1
    if (chartTime(continuous.value[middle]!) < time) from = middle + 1
    else to = middle
  }
  return from
}

function nearestAnchor(time: Time) {
  const right = indexOfTime(time)
  if (right === 0) return 0
  if (right === continuous.value.length) return right - 1
  const next = chartTime(continuous.value[right]!)
  if (next === time) return right
  const previous = chartTime(continuous.value[right - 1]!)
  const seconds = (value: Time) => typeof value === 'number' ? value : Date.parse(String(value)) / 1000
  return seconds(time) - seconds(previous) < seconds(next) - seconds(time) ? right - 1 : right
}

function zoomStart(anchor: number, fraction: number, width: number) {
  return anchor + 0.5 - fraction * (width + 1)
}

function goalRange(goal: ViewportGoal, plotWidth: number) {
  const anchor = nearestAnchor(goal.anchor)
  const width = Math.min(goal.width, maxZoomWidth(plotWidth))
  const from = goal.kind === 'zoom' ? zoomStart(anchor, goal.fraction, width) : anchor + goal.offset - goal.distance
  return { anchor, from, width }
}

function targetBounds(from: number, to: number) {
  const last = continuous.value.length - 1
  const firstBar = continuous.value[Math.max(0, Math.min(last, Math.floor(from)))]
  const lastBar = continuous.value[Math.max(0, Math.min(last, Math.ceil(to)))]
  if (!firstBar || !lastBar) return undefined
  return { from: firstBar.time ?? firstBar.startDate, through: lastBar.time ?? lastBar.startDate }
}

function planRender() {
  if (frame !== undefined) return
  frame = requestAnimationFrame(() => {
    frame = undefined
    render()
  })
}
let displayedMode: ChartMode | undefined
let displayedGaps: typeof props.unverifiedRanges
let requestedStart: string | undefined
let lastRange: { from: number; to: number; first: Time; last: Time } | undefined
let older = createEdgeMonitor()
let newer = createEdgeMonitor()
let direction = 0
function resetPrediction() {
  lastRange = undefined
  older = createEdgeMonitor()
  newer = createEdgeMonitor()
  direction = 0
  pageTimes.length = 0
  requestAt = undefined
}
let requestAt: number | undefined
const pageTimes: number[] = []

function assessRange(range: { from: number; to: number } | null | undefined) {
  if (!range || !displayed.length) return
  const firstVisible = Math.max(0, Math.min(displayed.length - 1, Math.floor(range.from)))
  const lastVisible = Math.max(firstVisible, Math.min(displayed.length - 1, Math.floor(range.to)))
  const firstBar = displayed[firstVisible]
  const lastBar = displayed[lastVisible]
  followingLatest.value = range.to + windowStart >= continuous.value.length - 1
  planProfile()
  if ((windowStart > 0 && range.from < 64)
      || (windowStart + displayed.length < continuous.value.length && range.to > displayed.length - 64)) {
    planRender()
  }
  const globalRange = { from: range.from + windowStart, to: range.to + windowStart }
  const now = performance.now()
  const visibleBars = Math.max(1, Math.ceil(range.to - range.from + 1))
  const first = chartTime(continuous.value[0]!)
  const last = chartTime(continuous.value[continuous.value.length - 1]!)
  // Rebase the old viewport before counting movement. A prepended page
  // changes logical indices even when the user has not moved.
  const addedLeft = lastRange && first < lastRange.first ? indexOfTime(lastRange.first) : 0
  const addedRight = lastRange && last > lastRange.last ? continuous.value.length - indexOfTime(lastRange.last) - 1 : 0
  const prior = lastRange && first <= lastRange.first && last >= lastRange.last ? lastRange : undefined
  const left = prior ? Math.max(0, prior.from + addedLeft - globalRange.from) : 0
  const right = prior ? Math.max(0, globalRange.to - prior.to - addedLeft) : 0
  if (left > .001 || right > .001) direction = left > .001 && right > .001 ? 0 : left > right ? -1 : 1
  lastRange = { ...globalRange, first, last }
  const past = older(now, left, addedLeft, globalRange.from, visibleBars, pageTimes)
  const future = newer(now, right, addedRight, continuous.value.length - 1 - globalRange.to, visibleBars, pageTimes)
  const scale = chart?.timeScale()
  const goal = viewportGoal && scale ? goalRange(viewportGoal, scale.width()) : undefined
  const targetFrom = goal?.from ?? globalRange.from - (direction <= 0 ? past.forecast : 0)
  const targetTo = goal ? goal.from + goal.width : globalRange.to + (direction >= 0 ? future.forecast : 0)
  const approaching = direction <= 0 || !!goal
  const needEarlier = globalRange.from <= visibleBars || (approaching && (targetFrom < 0 ||
    globalRange.from <= past.lead || (past.urgent && globalRange.from <= visibleBars * 4)))
  let target = targetFrom !== globalRange.from || targetTo !== globalRange.to
    ? targetBounds(targetFrom, targetTo) : undefined
  if (atGap.value && needEarlier) {
    const boundary = continuous.value[0]?.time
    const previous = props.bars[props.bars.length - continuous.value.length - 1]?.time
    if (boundary && previous) target = { from: previous, through: boundary }
  }
  emit('visibleStart', firstBar?.time ?? firstBar?.startDate, lastBar?.time ?? lastBar?.startDate, target)
  if (atGap.value || !needEarlier) {
    requestedStart = undefined
    emit('cancelHistoryDemand')
  } else if (requestedStart !== rangeStart
    && props.historyState !== 'error' && props.historyState !== 'end') {
    requestedStart = rangeStart
    requestAt ??= now
    emit('requestHistory')
  }
}

function showLatest() {
  finishDrag()
  viewportGoal = undefined
  followingLatest.value = true
  active.value = undefined
  chart?.clearCrosshairPosition()
  render(true)
  chart?.timeScale().scrollToPosition(0, false)
  emit('returnLatest')
}

function handleDrag(event: PointerEvent) {
  if (pointerX === undefined || !event.buttons || pinchDistance !== undefined || event.isPrimary === false) return
  const scale = chart?.timeScale()
  const range = pendingRange ?? scale?.getVisibleLogicalRange()
  if (!scale || !range) return
  const delta = event.clientX - pointerX
  if (!delta) return
  pointerX = event.clientX
  const width = range.to - range.from
  const shift = delta * (width + 1) / Math.max(1, scale.width())
  if (!drag || (viewportGoal?.kind === 'pan' && shift < 0)) {
    const index = Math.max(0, Math.min(displayed.length - 1, Math.floor(range.from)))
    const anchor = displayed[index]
    if (!anchor) return
    drag = { kind: 'pan', anchor: chartTime(anchor), offset: range.from - index, width, distance: 0 }
  }
  drag = { ...drag, distance: drag.distance + shift }
  // Pan inside the materialized series without rebuilding the two panes.
  // assessRange replenishes the buffer near either edge after the draw.
  const target = goalRange(drag, scale.width())
  const from = target.from - windowStart
  const to = from + target.width
  if (from >= 0 && to <= displayed.length - 1 + futureSpan()) {
    viewportGoal = undefined
    followingLatest.value = to + windowStart >= continuous.value.length - 1
    pendingRange = { from, to }
    scale.setVisibleLogicalRange(pendingRange)
    return
  }
  viewportGoal = drag
  // The chart schedules its own draw. Queuing a second frame delays the first movement.
  render()
}

function candleData(bar: Bar) {
  return { time: chartTime(bar), open: bar.open, high: bar.high, low: bar.low, close: bar.close }
}

function lineData(bar: Bar) {
  return { time: chartTime(bar), value: bar.close }
}

function volumeData(bar: Bar) {
  return { time: chartTime(bar), value: bar.volume, color: bar.close >= bar.open ? '#ed8192' : '#7ba3ed' }
}

function pointTime(position: number): Time | undefined {
  const bar = continuous.value[position]
  return bar ? chartTime(bar) : future.value[position - continuous.value.length]
}

function indicatorData(line: IndicatorLine, position: number) {
  const time = pointTime(position)!
  const value = lineValueAt(line, leadingBars.value.length + position)
  if (value == null) return { time }
  if (line.kind === 'histogram') return { time, value, color: value >= 0 ? '#ed8192' : '#7ba3ed' }
  return { time, value }
}

function reachesEnd() {
  return displayed.length > 0 && windowStart + displayed.length === continuous.value.length
}

// 미래 위치는 최신 봉까지 그린 창에서만 붙인다. 중간 창 뒤에 붙이면 시간축에 빈 구간이 생긴다.
function futureSpan() {
  return reachesEnd() ? future.value.length : 0
}

function positions(line: IndicatorLine) {
  const extra = line.shift && line.shift > 0 ? Math.min(line.shift, futureSpan()) : 0
  return Array.from({ length: displayed.length + extra }, (_, offset) => windowStart + offset)
}

function updateCloud() {
  const spanA = lines.value.find(line => line.key === 'ichiSpanA')
  const spanB = lines.value.find(line => line.key === 'ichiSpanB')
  if (!spanA || !spanB) return
  const leading = leadingBars.value.length
  const points: CloudPoint[] = []
  for (const position of positions(spanA)) {
    const a = lineValueAt(spanA, leading + position)
    const b = lineValueAt(spanB, leading + position)
    if (a !== null && b !== null) points.push({ time: pointTime(position)!, a, b })
  }
  cloud.setPoints(points)
}

function currentRange() {
  return pendingRange ?? chart?.timeScale().getVisibleLogicalRange() ?? undefined
}

function fillIndicators(only?: ReadonlySet<string>) {
  const before = currentRange()
  for (const line of lines.value) {
    if (only && !only.has(line.key)) continue
    indicatorSeries.get(line.key)?.series.setData(positions(line).map(position => indicatorData(line, position)))
  }
  updateCloud()
  keepFutureEdge(before)
}

// 미래 위치가 생기거나 사라지면 라이브러리는 오른쪽 끝 고정 때문에 화면을 그만큼 밀어 버린다.
// 최신 화면을 따라가는 중이면 데이터를 바꾸기 전의 실제 봉 폭을 지키고 미래 위치만 오른쪽에 둔다.
function keepFutureEdge(before: { from: number; to: number } | undefined) {
  const span = futureSpan()
  if (span === shownFuture) return
  shownFuture = span
  const scale = chart?.timeScale()
  if (!scale || !before || !followingLatest.value || displayed.length < 2) return
  const last = displayed.length - 1
  const barWidth = Math.max(1, Math.min(before.to, last) - before.from)
  pendingRange = { from: last - barWidth, to: last + span }
  scale.setVisibleLogicalRange(pendingRange)
}

// 매물대는 보이는 구간 기준이라 화면 이동마다 다시 모으되 한 프레임에 한 번만 계산한다.
function planProfile() {
  if (!showProfile.value || profileFrame !== undefined) return
  profileFrame = requestAnimationFrame(() => {
    profileFrame = undefined
    const range = pendingRange ?? chart?.timeScale().getVisibleLogicalRange()
    if (!range || !displayed.length) return
    const from = Math.max(0, Math.floor(range.from))
    const to = Math.min(displayed.length - 1, Math.ceil(range.to))
    profileBars.setProfile(volumeProfile(toIndicatorBars(displayed.slice(from, to + 1)), 20))
  })
}

function syncPrimitives() {
  const spanA = lines.value.some(line => line.key === 'ichiSpanA') ? indicatorSeries.get('ichiSpanA')?.series : undefined
  if (spanA !== cloudHost) {
    cloudHost?.detachPrimitive(cloud)
    spanA?.attachPrimitive(cloud)
    cloudHost = spanA
  }
  const price = !showProfile.value ? undefined : props.mode === 'candles' ? candles : line
  if (price !== profileHost) {
    profileHost?.detachPrimitive(profileBars)
    price?.attachPrimitive(profileBars)
    profileHost = price
  }
  if (cloudHost) updateCloud()
  planProfile()
}

function priceRange(range: { min: number; max: number }) {
  return () => ({ priceRange: { minValue: range.min, maxValue: range.max } })
}

function paneIndex(pane: IndicatorPane) {
  if (pane === 'PRICE') return 0
  if (pane === 'VOLUME') return 1
  return 2 + panels.value.indexOf(pane)
}

function createIndicatorSeries(line: IndicatorLine) {
  if (!chart) return
  const pane = paneIndex(line.pane)
  const options = { color: line.color, lineWidth: 1, priceLineVisible: false, lastValueVisible: false } as const
  const series = line.kind === 'histogram'
    ? chart.addSeries(HistogramSeries, { ...options, color: undefined }, pane)
    : chart.addSeries(LineSeries, {
      ...options,
      // 거래량 이동평균은 거래량 막대와 같은 축을 써야 높이를 비교할 수 있다.
      ...(line.pane === 'VOLUME' ? { priceScaleId: '' } : {}),
      ...(line.kind === 'points' ? { lineVisible: false, pointMarkersVisible: true, pointMarkersRadius: 1.5 } : {}),
      ...(line.range ? { autoscaleInfoProvider: priceRange(line.range) } : {}),
    }, pane)
  for (const price of line.levels ?? []) {
    series.createPriceLine({ price, color: '#94a3b8', lineWidth: 1, lineStyle: LineStyle.Dashed, axisLabelVisible: true })
  }
  indicatorSeries.set(line.key, { pane: line.pane, series })
}

// 보조 패널은 고정 높이로 쌓고 늘어난 만큼 차트 높이를 키워 가격 영역을 지킨다.
function layoutPanes() {
  const panes = chart?.panes() ?? []
  panes[0]?.setStretchFactor(baseHeight.value - 80)
  panes[1]?.setStretchFactor(80)
  panels.value.forEach((_, index) => panes[2 + index]?.setStretchFactor(indicatorPanelHeight))
}

// 지표를 켜고 끌 때는 지표 시리즈만 바꾸고 가격·거래량은 다시 그리지 않는다.
function syncIndicatorSeries() {
  if (!chart) return
  const before = currentRange()
  const wanted = new Map(lines.value.map(line => [line.key, line]))
  const shownPanels = panelOrder.filter(pane => [...indicatorSeries.values()].some(shown => shown.pane === pane))
  const panelsChanged = panels.value.join() !== shownPanels.join()
  // 패널 구성이 바뀌면 보조 패널 시리즈를 다시 만들어 pane 번호를 맞춘다.
  for (const [key, { pane, series }] of indicatorSeries) {
    if (wanted.has(key) && !(panelsChanged && pane !== 'PRICE' && pane !== 'VOLUME')) continue
    if (series === cloudHost) {
      series.detachPrimitive(cloud)
      cloudHost = undefined
    }
    chart.removeSeries(series)
    indicatorSeries.delete(key)
  }
  const created = new Set<string>()
  for (const line of lines.value) {
    if (indicatorSeries.has(line.key)) continue
    createIndicatorSeries(line)
    created.add(line.key)
  }
  if (created.size && displayed.length) fillIndicators(created)
  if (panelsChanged) layoutPanes()
  syncPrimitives()
  // 일목을 끄면 채울 선이 없어도 미래 위치가 사라지므로 여기서도 오른쪽 끝을 맞춘다.
  keepFutureEdge(before)
}

function fitLatestRange() {
  const scale = chart?.timeScale()
  if (!scale) return
  if (displayed.length < 2 || scale.width() <= 0) {
    pendingRange = undefined
    scale.fitContent()
    return
  }
  const to = displayed.length - 1
  const extra = futureSpan()
  shownFuture = extra
  pendingRange = { from: Math.max(0, to - maxZoomWidth(scale.width()) + extra), to: to + extra }
  scale.setVisibleLogicalRange(pendingRange)
}

function resizeRange() {
  if (viewportGoal) {
    planRender()
    return
  }
  const scale = chart?.timeScale()
  const range = pendingRange ?? scale?.getVisibleLogicalRange()
  if (!scale || !range || scale.width() <= 0 || displayed.length < 2) return
  // 크기 알림 시 표시 범위는 변경 전 좌표일 수 있다. 기존 간격이 유효하면 차트가 그대로 유지한다.
  if (!pendingRange && scale.options().barSpacing >= minimumBarSpacing) return
  const limit = maxZoomWidth(scale.width())
  if (range.to - range.from <= limit + 1e-6) return
  // 가격축이 넓어지면 최신 또는 과거 화면의 오른쪽 시점을 유지한다.
  pendingRange = { from: range.to - limit, to: range.to }
  scale.setVisibleLogicalRange(pendingRange)
}

function render(latest = false, focusIndex?: number) {
  const scale = chart?.timeScale()
  if (!scale) return
  const visible = pendingRange ?? scale.getVisibleLogicalRange()
  const oldAnchorIndex = visible ? Math.max(0, Math.min(displayed.length - 1, Math.floor(visible.from))) : 0
  const oldAnchor = displayed[oldAnchorIndex]
  const anchor = oldAnchor ? nearestAnchor(chartTime(oldAnchor)) : -1
  const keepRange = !!visible && !!oldAnchor && anchor < continuous.value.length && !!continuous.value.length
  // 일목 미래 위치는 실제 봉이 아니므로 화면 폭은 실제 봉 구간만으로 잰다. 미래 위치는 아래에서 오른쪽에 다시 붙인다.
  const barRight = displayed.length ? Math.min(visible?.to ?? 0, displayed.length - 1) : visible?.to ?? 0
  let visibleWidth = visible ? Math.max(0, barRight - visible.from) : 0
  const buffer = Math.max(384, Math.ceil((canvas.value?.clientWidth ?? 0) / 4) * 2)
  const goal = latest || focusIndex !== undefined ? undefined : viewportGoal
  const shouldFollow = !goal && focusIndex === undefined && (latest || followingLatest.value)
  const expiredAnchor = oldAnchor && continuous.value[0] && chartTime(oldAnchor) < chartTime(continuous.value[0])
  let newFrom = keepRange && !expiredAnchor ? Math.max(0, anchor + visible.from - oldAnchorIndex) : 0
  if (goal && continuous.value.length > 1) {
    const { anchor: goalAnchor, width: targetWidth, from: intendedFrom } = goalRange(goal, scale.width())
    visibleWidth = Math.min(targetWidth, continuous.value.length - 1)
    const availableFrom = goal.kind === 'zoom' ? zoomStart(goalAnchor, goal.fraction, visibleWidth) : intendedFrom
    newFrom = Math.max(0, Math.min(continuous.value.length - 1 - visibleWidth, availableFrom))
    if (intendedFrom >= 0 || (props.historyState === 'end' && !atGap.value)) viewportGoal = undefined
  } else if (focusIndex !== undefined) newFrom = Math.max(0, focusIndex - visibleWidth / 2)
  else if (shouldFollow) newFrom = Math.max(0, continuous.value.length - 1 - visibleWidth)
  visibleWidth = Math.min(visibleWidth, Math.max(0, continuous.value.length - 1))
  newFrom = Math.min(newFrom, Math.max(0, continuous.value.length - 1 - visibleWidth))
  const newStart = keepRange || shouldFollow || focusIndex !== undefined ? Math.max(0, Math.floor(newFrom) - buffer) : 0
  const to = shouldFollow ? continuous.value.length : Math.min(continuous.value.length, Math.ceil(newFrom + visibleWidth) + buffer)
  const slice = continuous.value.slice(newStart, to)
  const sameWindow = windowStart === newStart
  applying = true

  const last = slice[slice.length - 1]
  const replacedLast = slice[displayed.length - 1]
  const sameShape = sameWindow && displayed.length > 0
    && slice.length >= displayed.length && slice.length <= displayed.length + 1
    && displayed.every((bar, index) => index === displayed.length - 1 || bar === slice[index])
  const previousLast = displayed[displayed.length - 1]
  const sameBars = sameShape && slice.length === displayed.length && last === previousLast
    && displayedGaps === props.unverifiedRanges
  const unchanged = displayedMode === props.mode && sameBars
  const canUpdate = displayedMode === props.mode && !props.unverifiedRanges?.length && sameShape && last && replacedLast
    && key(previousLast!) === key(replacedLast)
    && (slice.length === displayed.length || previousLast === replacedLast)

  if (!unchanged && canUpdate) {
    if (props.mode === 'candles') candles?.update(candleData(last))
    else if (line) {
      const data = lineData(last)
      line.update(data)
    }
    volume?.update(volumeData(last))
    for (const line of lines.value) {
      if (!line.shift) indicatorSeries.get(line.key)?.series.update(indicatorData(line, newStart + slice.length - 1))
    }
  } else if (!unchanged) {
    const intraday = Boolean(slice[0]?.time)
    if (displayedMode !== props.mode) {
      candles?.applyOptions({ visible: props.mode === 'candles' })
      line?.applyOptions({ visible: props.mode === 'line' })
      if (displayedMode === 'candles') candles?.setData([])
      if (displayedMode === 'line') line?.setData([])
    }
    if (intraday !== Boolean(displayed[0]?.time)) {
      chart?.applyOptions({ timeScale: { timeVisible: intraday, secondsVisible: intraday } })
    }
    if (props.mode === 'candles') candles?.setData(slice.map(candleData))
    else line?.setData(slice.map(lineData))
    if (!sameBars) volume?.setData(slice.map(volumeData))
  }
  displayed = slice
  windowStart = newStart
  if (!unchanged && canUpdate) {
    // 위치를 옮겨 그리는 일목 선은 마지막 점 하나로 갱신할 수 없어 그 선만 다시 채운다.
    const shifted = new Set(lines.value.filter(line => line.shift).map(line => line.key))
    if (shifted.size) fillIndicators(shifted)
    planProfile()
  } else if (!unchanged) {
    syncIndicatorSeries()
    fillIndicators()
  }
  displayedMode = props.mode
  displayedGaps = props.unverifiedRanges
  rangeStart = continuous.value[0] ? key(continuous.value[0]) : undefined
  let applied: { from: number; to: number } | undefined
  if (keepRange && visibleWidth > 0 && (!sameWindow || (!unchanged && !canUpdate) || latest || !!goal || focusIndex !== undefined)) {
    // 최신 화면을 따라갈 때는 일목 미래 구름까지 오른쪽 끝에 보이게 한다.
    const left = newFrom - newStart
    applied = { from: left, to: left + visibleWidth + (shouldFollow ? futureSpan() : 0) }
    if (shouldFollow) shownFuture = futureSpan()
    // setData가 옮긴 이전 좌표를 다음 페이지의 기준으로 삼지 않도록 그리기까지 보존한다.
    pendingRange = applied
    scale.setVisibleLogicalRange(applied)
  } else if ((!keepRange || !visibleWidth) && !unchanged && !canUpdate) {
    if (active.value && !slice.some(bar => key(bar) === active.value)) active.value = undefined
    // 첫 그리기 전에 선조회가 끝나도 라이브러리의 임시 배율로 되돌아가지 않는다.
    if (!visible && slice.length > 1 && scale.width() > 0 && scale.getVisibleLogicalRange()) {
      fitLatestRange()
    } else {
      pendingRange = undefined
      scale.fitContent()
    }
  }
  applying = false
  // The library can return the old indices until its next draw.
  assessRange(pendingRange ?? scale.getVisibleLogicalRange())
}

onMounted(() => {
  if (!canvas.value) return
  chart = createChart(canvas.value, {
    autoSize: true,
    height: 340,
    handleScroll: { pressedMouseMove: false, horzTouchDrag: false },
    handleScale: { mouseWheel: false, pinch: false },
    timeScale: {
      minBarSpacing: minimumBarSpacing, fixLeftEdge: true, fixRightEdge: true,
      timeVisible: Boolean(continuous.value[0]?.time),
      secondsVisible: Boolean(continuous.value[0]?.time),
      tickMarkFormatter: (time: Time) => typeof time === 'number' ? koreanClock.format(time * 1000) : null,
    },
    localization: { timeFormatter: (time: Time) => typeof time === 'number' ? koreanTime.format(time * 1000) : String(time) },
    layout: { attributionLogo: false, textColor: '#62687e' },
    grid: { vertLines: { color: '#edf1f5' }, horzLines: { color: '#edf1f5' } },
  })
  displayedMode = props.mode
  candles = chart.addSeries(CandlestickSeries, {
    upColor: '#e03250', downColor: '#246bea', wickUpColor: '#e03250', wickDownColor: '#246bea',
    borderVisible: false, visible: displayedMode === 'candles',
  })
  line = chart.addSeries(LineSeries, { color: '#5134c4', lineWidth: 2, visible: displayedMode === 'line' })
  // 마지막 거래량의 수평선은 한 픽셀 높이의 다른 거래량 막대를 덮을 수 있다.
  volume = chart.addSeries(HistogramSeries, {
    priceScaleId: '', priceFormat: { type: 'volume' }, priceLineVisible: false,
  }, 1)
  layoutPanes()
  window.addEventListener('resize', resizeBase)
  chart.timeScale().subscribeVisibleLogicalRangeChange(range => {
    pendingRange = undefined
    if (!applying) {
      // 축 너비 변경 뒤 첫 맞춤이 적용되면 실제 간격을 다시 확인한다.
      if (range && range.to - range.from > maxZoomWidth(chart?.timeScale().width() ?? 0) + 1e-6) resizeRange()
      assessRange(pendingRange ?? range)
    }
  })
  chart.timeScale().subscribeSizeChange(resizeRange)
  chart.subscribeCrosshairMove(({ time }) => {
    if (typeof time === 'string' || typeof time === 'number') active.value = String(time)
    else if (typeof time === 'object' && time !== null) {
      const day = time as BusinessDay
      active.value = [day.year, String(day.month).padStart(2, '0'), String(day.day).padStart(2, '0')].join('-')
    }
  })
  if (continuous.value.length) render()
})

function step(delta: number) {
  if (!selected.value) return
  const index = selectedIndex.value
  if (delta < 0 && index === 0 && !atGap.value) emit('requestHistory')
  const nextIndex = Math.max(0, Math.min(continuous.value.length - 1, index + delta))
  const next = continuous.value[nextIndex]
  if (next) {
    const range = pendingRange ?? chart?.timeScale().getVisibleLogicalRange()
    const position = nextIndex - windowStart
    if (position < 0 || position >= displayed.length || (range && (position < range.from || position > range.to))) {
      viewportGoal = undefined
      render(false, nextIndex)
    }
    active.value = key(next)
    const time = chartTime(next)
    const series = props.mode === 'candles' ? candles : line
    if (series) chart?.setCrosshairPosition(next.close, time, series)
  }
}

watch(() => [continuous.value, props.mode, props.unverifiedRanges], () => {
  if (!continuous.value.length) {
    finishDrag()
    pendingRange = undefined
    viewportGoal = undefined
    followingLatest.value = true
    requestedStart = undefined
    resetPrediction()
  }
  render()
}, { flush: 'post' })
watch(() => props.indicators, syncIndicatorSeries, { deep: true, flush: 'post' })
watch(() => props.mode, syncPrimitives, { flush: 'post' })
watch(chartHeight, layoutPanes, { flush: 'post' })
function resizeBase() {
  baseHeight.value = chartBaseHeight()
}
watch(() => props.contextBars, () => {
  if (displayed.length) fillIndicators()
}, { flush: 'post' })
watch(() => props.historyState, state => {
  if (state === 'idle') {
    if (requestAt !== undefined) {
      pageTimes.push(performance.now() - requestAt)
      if (pageTimes.length > 20) pageTimes.shift()
      requestAt = undefined
    }
    requestedStart = undefined
    assessRange(pendingRange ?? chart?.timeScale().getVisibleLogicalRange())
  }
}, { flush: 'post' })
watch(() => props.fitRevision, () => {
  pendingRange = undefined
  applying = true
  followingLatest.value = true
  requestedStart = undefined
  viewportGoal = undefined
  resetPrediction()
  fitLatestRange()
  applying = false
}, { flush: 'post' })
onUnmounted(() => {
  if (frame !== undefined) cancelAnimationFrame(frame)
  if (profileFrame !== undefined) cancelAnimationFrame(profileFrame)
  window.removeEventListener('resize', resizeBase)
  chart?.remove()
})
</script>

<template>
  <figure class="price-chart">
    <figcaption>수정주가 · 거래량</figcaption>
    <ChartIndicatorLegend v-if="legend.length" :entries="legend" :in-progress="selected?.status === 'IN_PROGRESS'" />
    <div class="canvas-wrap">
      <div ref="canvas" class="canvas" aria-hidden="true" :style="{ height: `${chartHeight}px` }" @pointerdown="startDrag" @wheel="zoomOutOrIn"
        @touchstart="pinch" @touchmove="pinch" @touchend="pinch" @touchcancel="pinch"
        @pointermove="handleDrag" @pointerup="finishDrag" @pointercancel="finishDrag"></div>
      <div v-if="atGap" class="history-gap" aria-hidden="true"></div>
    </div>
    <p v-if="atGap" class="history-gap-note" role="status">이전 거래 이력이 확인되지 않았습니다.</p>
    <button v-if="selected && !followingLatest" type="button" class="latest" @click="showLatest">최신 이동</button>
    <div v-if="selected" tabindex="0" class="inspection" aria-label="봉 상세 정보, 좌우 방향키로 거래일 이동"
      @keydown.left.prevent="step(-1)" @keydown.right.prevent="step(1)">
      <button type="button" aria-label="이전 봉" @click="step(-1)">‹</button>
      <div aria-live="polite">
        <strong>{{ selected.time ? koreanTime.format(new Date(selected.time)) : selected.startDate }}<template v-if="selected.endDate !== selected.startDate"> ~ {{ selected.endDate }}</template></strong>
        <span v-if="selected.status === 'IN_PROGRESS'">진행 중</span>
        <span v-else-if="selected.status === 'UNKNOWN'">확정 여부 미확인</span>
        <dl>
          <template v-if="mode === 'candles'">
            <div><dt>시가</dt><dd>{{ number.format(selected.open) }}원</dd></div>
            <div><dt>고가</dt><dd>{{ number.format(selected.high) }}원</dd></div>
            <div><dt>저가</dt><dd>{{ number.format(selected.low) }}원</dd></div>
          </template>
          <div><dt>종가</dt><dd>{{ number.format(selected.close) }}원</dd></div>
          <div><dt>거래량</dt><dd>{{ number.format(selected.volume) }}주</dd></div>
          <div v-for="entry in barLegend" :key="entry.group" class="indicator-value">
            <dt>{{ entry.group }}</dt>
            <dd>
              <template v-for="(item, index) in entry.items" :key="index"><template v-if="index"> · </template><template v-if="item.name">{{ `${item.name} ` }}</template>{{ item.value ?? '계산 구간 부족' }}</template>
            </dd>
          </div>
        </dl>
      </div>
      <button type="button" aria-label="다음 봉" @click="step(1)">›</button>
    </div>
  </figure>
</template>

<style scoped>
.price-chart { margin:0; }
.canvas { touch-action: pan-y; }
.canvas-wrap { position:relative; }
.history-gap { position:absolute; inset-block:0; left:0; border-left:2px dashed #8a530f; pointer-events:none; transform:translateX(-50%); }
.history-gap-note { margin:.4rem 0; font-size:.8rem; color:#704409; }
.canvas { width:100%; }
figcaption { font-size:.84rem; margin-bottom:.6rem; color:var(--muted); }
.inspection { display:flex; align-items:center; justify-content:space-between; gap:.8rem; margin-top:1rem; padding:1rem; background:#f7f8fc; border-radius:10px; font-size:.9rem; }
.inspection span { margin-left:.5rem; color:var(--accent); }
dl { display:flex; flex-wrap:wrap; gap:.4rem 1.2rem; margin:.4rem 0 0; }
dl div { display:flex; gap:.4rem; }
dt { color:var(--muted); }
dd { margin:0; font-weight:600; }
.price-chart .latest { font-size:.85rem; margin-top:.5rem; }
button { font-size:1.25rem; padding:.2rem .7rem; flex-shrink:0; }
@media(max-width:650px) {
 .inspection { padding:.65rem .35rem; gap:.5rem; font-size:.8rem; }
 dl div { width:100%; justify-content:space-between; }
}
</style>

