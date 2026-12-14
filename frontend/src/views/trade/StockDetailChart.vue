<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  CandlestickSeries, createChart, HistogramSeries, LineSeries,
  type BusinessDay, type IChartApi, type ISeriesApi,
} from 'lightweight-charts'
import type { Bar, ChartMode } from '@/types/stockDetail'

const props = defineProps<{ bars: Bar[]; mode: ChartMode }>()
const canvas = ref<HTMLDivElement>()
const active = ref<string>()
const selected = computed(() => props.bars.find(bar => bar.startDate === active.value) ?? props.bars[props.bars.length - 1])
const number = new Intl.NumberFormat('ko-KR')
let chart: IChartApi | undefined
let candles: ISeriesApi<'Candlestick'> | undefined
let line: ISeriesApi<'Line'> | undefined
let volume: ISeriesApi<'Histogram'> | undefined
let rangeStart: string | undefined

function render() {
  candles?.applyOptions({ visible: props.mode === 'candles' })
  line?.applyOptions({ visible: props.mode === 'line' })
  candles?.setData(props.bars.map(bar => ({
    time: bar.startDate, open: bar.open, high: bar.high, low: bar.low, close: bar.close,
  })))
  line?.setData(props.bars.map(bar => ({ time: bar.startDate, value: bar.close })))
  volume?.setData(props.bars.map(bar => ({
    time: bar.startDate, value: bar.volume, color: bar.close >= bar.open ? '#b55c60' : '#567ca3',
  })))
  const nextStart = props.bars[0]?.startDate
  if (nextStart !== rangeStart) {
    rangeStart = nextStart
    chart?.timeScale().fitContent()
  }
}

onMounted(() => {
  if (!canvas.value) return
  chart = createChart(canvas.value, {
    autoSize: true,
    height: 340,
    layout: { attributionLogo: true, textColor: '#26364b' },
    grid: { vertLines: { color: '#edf1f5' }, horzLines: { color: '#edf1f5' } },
  })
  candles = chart.addSeries(CandlestickSeries, {
    upColor: '#b33440', downColor: '#1c5d9b', wickUpColor: '#b33440', wickDownColor: '#1c5d9b',
    borderVisible: false,
  })
  line = chart.addSeries(LineSeries, { color: '#26597d', lineWidth: 2 })
  volume = chart.addSeries(HistogramSeries, { priceScaleId: '', priceFormat: { type: 'volume' } }, 1)
  chart.panes()[1]?.setHeight(80)
  chart.subscribeCrosshairMove(({ time }) => {
    if (typeof time === 'string') active.value = time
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
    active.value = next.startDate
    const series = props.mode === 'candles' ? candles : line
    if (series) chart?.setCrosshairPosition(next.close, next.startDate, series)
  }
}

watch(() => [props.bars, props.mode], render)
onUnmounted(() => chart?.remove())
</script>

<template>
  <figure class="price-chart">
    <figcaption>수정주가 · 거래량</figcaption>
    <div ref="canvas" class="canvas" aria-hidden="true"></div>
    <div v-if="selected" tabindex="0" class="inspection" aria-label="봉 상세 정보, 좌우 방향키로 거래일 이동"
      @keydown.left.prevent="step(-1)" @keydown.right.prevent="step(1)">
      <button type="button" aria-label="이전 봉" @click="step(-1)">‹</button>
      <div aria-live="polite">
        <strong>{{ selected.startDate }}<template v-if="selected.endDate !== selected.startDate"> ~ {{ selected.endDate }}</template></strong>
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
.price-chart { margin: 0; padding: .75rem; border: 1px solid #d8e0e9; border-radius: .5rem; }
.canvas { width: 100%; }
figcaption { margin-bottom: .45rem; color: #37465a; }
.inspection { display: flex; align-items: flex-start; justify-content: space-between; gap: .5rem; padding: .5rem; }
.inspection span { margin-left: .5rem; }
dl { display: flex; flex-wrap: wrap; gap: .4rem 1rem; margin: .4rem 0 0; }
dl div { display: flex; gap: .3rem; }
dd { margin: 0; }
button { font-size: 1.2rem; min-width: 2rem; }
</style>
