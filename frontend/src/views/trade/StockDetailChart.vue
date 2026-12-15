<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  CandlestickSeries, createChart, HistogramSeries, LineSeries,
  type BusinessDay, type IChartApi, type ISeriesApi, type Time, type UTCTimestamp,
} from 'lightweight-charts'
import type { Bar, ChartMode } from '@/types/stockDetail'

const props = defineProps<{ bars: Bar[]; mode: ChartMode; fitRevision?: number }>()
const emit = defineEmits<{ requestHistory: [] }>()
const canvas = ref<HTMLDivElement>()
const active = ref<string>()
function chartTime(bar: Bar): Time {
  return bar.time ? (Date.parse(bar.time) / 1000) as UTCTimestamp : bar.startDate
}
function key(bar: Bar) { return String(chartTime(bar)) }
const selected = computed(() => props.bars.find(bar => key(bar) === active.value) ?? props.bars[props.bars.length - 1])
const koreanTime = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'short', timeStyle: 'medium', timeZone: 'Asia/Seoul' })
const koreanClock = new Intl.DateTimeFormat('ko-KR', { timeStyle: 'medium', timeZone: 'Asia/Seoul' })
const number = new Intl.NumberFormat('ko-KR')
let chart: IChartApi | undefined
let candles: ISeriesApi<'Candlestick'> | undefined
let line: ISeriesApi<'Line'> | undefined
let volume: ISeriesApi<'Histogram'> | undefined
let rangeStart: string | undefined
let applying = false
let lastInteraction = -Infinity

function chartInteraction() {
  lastInteraction = performance.now()
}

function render() {
  const scale = chart?.timeScale()
  const visible = scale?.getVisibleLogicalRange()
  const previousStart = rangeStart
  applying = true
  candles?.applyOptions({ visible: props.mode === 'candles' })
  line?.applyOptions({ visible: props.mode === 'line' })
  const intraday = Boolean(props.bars[0]?.time)
  chart?.applyOptions({ timeScale: { timeVisible: intraday, secondsVisible: intraday } })
  candles?.setData(props.bars.map(bar => ({
    time: chartTime(bar), open: bar.open, high: bar.high, low: bar.low, close: bar.close,
  })))
  line?.setData(props.bars.map(bar => ({ time: chartTime(bar), value: bar.close })))
  volume?.setData(props.bars.map(bar => ({
    time: chartTime(bar), value: bar.volume, color: bar.close >= bar.open ? '#ed8192' : '#7ba3ed',
  })))
  const first = props.bars[0]
  const nextStart = first ? key(first) : undefined
  if (nextStart !== rangeStart) {
    const added = props.bars.findIndex(bar => key(bar) === previousStart)
    rangeStart = nextStart
    if (added < 0) active.value = undefined
    if (visible && added > 0) {
      scale?.setVisibleLogicalRange({ from: visible.from + added, to: visible.to + added })
    } else {
      scale?.fitContent()
    }
  }
  applying = false
}

onMounted(() => {
  if (!canvas.value) return
  chart = createChart(canvas.value, {
    autoSize: true,
    height: 340,
    timeScale: {
      timeVisible: Boolean(props.bars[0]?.time),
      secondsVisible: Boolean(props.bars[0]?.time),
      tickMarkFormatter: (time: Time) => typeof time === 'number' ? koreanClock.format(time * 1000) : null,
    },
    localization: { timeFormatter: (time: Time) => typeof time === 'number' ? koreanTime.format(time * 1000) : String(time) },
    layout: { attributionLogo: false, textColor: '#62687e' },
    grid: { vertLines: { color: '#edf1f5' }, horzLines: { color: '#edf1f5' } },
  })
  candles = chart.addSeries(CandlestickSeries, {
    upColor: '#e03250', downColor: '#246bea', wickUpColor: '#e03250', wickDownColor: '#246bea',
    borderVisible: false,
  })
  line = chart.addSeries(LineSeries, { color: '#5134c4', lineWidth: 2 })
  volume = chart.addSeries(HistogramSeries, { priceScaleId: '', priceFormat: { type: 'volume' } }, 1)
  chart.panes()[1]?.setHeight(80)
  chart.timeScale().subscribeVisibleLogicalRangeChange(range => {
    if (!applying && range && range.from < 1 && performance.now() - lastInteraction < 750) {
      emit('requestHistory')
    }
  })
  chart.subscribeCrosshairMove(({ time }) => {
    if (typeof time === 'string' || typeof time === 'number') active.value = String(time)
    else if (typeof time === 'object' && time !== null) {
      const day = time as BusinessDay
      active.value = [day.year, String(day.month).padStart(2, '0'), String(day.day).padStart(2, '0')].join('-')
    }
  })
  render()
})

function step(delta: number) {
  if (!selected.value) return
  const index = props.bars.indexOf(selected.value)
  const next = props.bars[Math.max(0, Math.min(props.bars.length - 1, index + delta))]
  if (next) {
    active.value = key(next)
    const series = props.mode === 'candles' ? candles : line
    if (series) chart?.setCrosshairPosition(next.close, chartTime(next), series)
  }
}

watch(() => [props.bars, props.mode], render)
watch(() => props.fitRevision, () => {
  applying = true
  chart?.timeScale().fitContent()
  applying = false
}, { flush: 'post' })
onUnmounted(() => chart?.remove())
</script>

<template>
  <figure class="price-chart">
    <figcaption>수정주가 · 거래량</figcaption>
    <div ref="canvas" class="canvas" aria-hidden="true"
      @wheel.passive.capture="chartInteraction" @pointermove.capture="event => { if (event.buttons) chartInteraction() }"
      @touchmove.passive.capture="chartInteraction"></div>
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
        </dl>
      </div>
      <button type="button" aria-label="다음 봉" @click="step(1)">›</button>
    </div>
  </figure>
</template>

<style scoped>
.price-chart { margin:0; }
.canvas { width:100%; height:clamp(320px,43vh,510px); }
figcaption { font-size:.84rem; margin-bottom:.6rem; color:var(--muted); }
.inspection { display:flex; align-items:center; justify-content:space-between; gap:.8rem; margin-top:1rem; padding:1rem; background:#f7f8fc; border-radius:10px; font-size:.9rem; }
.inspection span { margin-left:.5rem; color:var(--accent); }
dl { display:flex; flex-wrap:wrap; gap:.4rem 1.2rem; margin:.4rem 0 0; }
dl div { display:flex; gap:.4rem; }
dt { color:var(--muted); }
dd { margin:0; font-weight:600; }
button { font-size:1.25rem; padding:.2rem .7rem; flex-shrink:0; }
@media(max-width:650px) {
 .inspection { padding:.65rem .35rem; gap:.5rem; font-size:.8rem; }
 dl div { width:100%; justify-content:space-between; }
}
</style>
