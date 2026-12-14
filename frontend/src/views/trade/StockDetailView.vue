<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useStockDetailStore } from '@/stores/stockDetail'
import { periods, type ChartMode, type Interval } from '@/types/stockDetail'
import StockDetailChart from './StockDetailChart.vue'

const route = useRoute()
const detail = useStockDetailStore()
const interval = ref<Interval>('DAY')
const range = ref(1)
const mode = ref<ChartMode>('candles')
const stockCode = computed(() => String(route.params.stockCode ?? ''))
const valid = computed(() => /^[0-9A-Z]{6}$/.test(stockCode.value))
const labels = { DAY: '일봉', WEEK: '주봉', MONTH: '월봉' }
const displayTime = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'medium', timeZone: 'Asia/Seoul' })
const number = new Intl.NumberFormat('ko-KR')
const signed = new Intl.NumberFormat('ko-KR', { signDisplay: 'exceptZero', maximumFractionDigits: 2 })

function selectInterval(next: Interval) {
  interval.value = next
  if (!periods[next].includes(range.value)) range.value = periods[next][0] ?? 1
}

watch([stockCode, interval, range], () => {
  if (!valid.value) detail.stop()
  else detail.setChoice({ stockCode: stockCode.value, interval: interval.value, rangeMonths: range.value })
}, { immediate: true })
onUnmounted(detail.stop)

function value(amount: number | null | undefined, unit: string, withSign = false) {
  return amount == null ? '확인 불가' : (withSign ? signed : number).format(amount) + unit
}
</script>

<template>
  <main class="stock-detail">
    <RouterLink :to="{ name: 'home' }">인기 종목으로 돌아가기</RouterLink>
    <p v-if="!valid" role="alert">종목을 찾을 수 없습니다.</p>
    <template v-else>
      <header>
        <h1>{{ detail.quote?.stockName ?? stockCode }}</h1>
        <span v-if="detail.quote?.stockName">{{ stockCode }} · KRX</span>
      </header>
      <p v-if="detail.quoteState === 'ACCESS_LOST' || detail.chartState === 'ACCESS_LOST'" role="alert">
        조회 권한을 다시 확인해 주세요.
        <RouterLink :to="{ name: 'login' }">로그인</RouterLink>
        <RouterLink :to="{ name: 'kiwoom-connection' }">모의투자 연결 설정</RouterLink>
      </p>
      <p v-else-if="detail.quoteState === 'NOT_FOUND'" role="alert">종목을 찾을 수 없습니다.</p>
      <template v-else>
        <section aria-label="현재가" class="quote">
          <p v-if="detail.quote">
            <strong>{{ value(detail.quote.currentPrice, '원') }}</strong>
            <span>전 거래일 대비 {{ value(detail.quote.changeAmount, '원', true) }} ({{ value(detail.quote.changeRatePercent, '%', true) }})</span>
          </p>
          <p v-if="detail.quote" class="timestamp">
            시세 확인 <time :datetime="detail.quote.observedAt">{{ displayTime.format(new Date(detail.quote.observedAt)) }}</time>
          </p>
          <p v-if="detail.quoteState === 'LOADING'" role="status">시세 불러오는 중</p>
          <p v-if="detail.quoteState === 'INTERRUPTED'" role="status">시세 갱신 중단 · 재연결 중</p>
          <p v-if="detail.quoteState === 'TEMPORARY_FAILURE'" role="status">현재가를 확인할 수 없습니다.</p>
        </section>
        <section aria-label="가격 차트" class="chart-section">
          <div class="controls">
            <div role="group" aria-label="봉 주기">
              <button v-for="(label, key) in labels" :key="key" type="button"
                :aria-pressed="interval === key" @click="selectInterval(key)">{{ label }}</button>
            </div>
            <div role="group" aria-label="조회 기간">
              <button v-for="months in periods[interval]" :key="months" type="button"
                :aria-pressed="range === months" @click="range = months">{{ months }}개월</button>
            </div>
            <div role="group" aria-label="차트 보기">
              <button type="button" :aria-pressed="mode === 'candles'" @click="mode = 'candles'">캔들</button>
              <button type="button" :aria-pressed="mode === 'line'" @click="mode = 'line'">종가 선</button>
            </div>
          </div>
          <StockDetailChart v-if="detail.bars.length" :bars="detail.bars" :mode="mode" />
          <p v-if="detail.chartObservedAt" class="timestamp">
            차트 확인 <time :datetime="detail.chartObservedAt">{{ displayTime.format(new Date(detail.chartObservedAt)) }}</time>
          </p>
          <p v-if="detail.chartState === 'LOADING'" role="status">차트 불러오는 중</p>
          <p v-if="detail.chartState === 'EMPTY'" role="status">선택한 기간에 거래 데이터가 없습니다.</p>
          <p v-if="detail.chartState === 'INTERRUPTED'" role="status">차트 갱신 중단 · 재연결 중</p>
          <p v-if="detail.chartState === 'TEMPORARY_FAILURE'" role="status">차트를 확인할 수 없습니다.</p>
        </section>
        <button v-if="[detail.quoteState, detail.chartState].some(state => state === 'INTERRUPTED' || state === 'TEMPORARY_FAILURE')"
          type="button" @click="detail.retry()">다시 시도</button>
      </template>
    </template>
  </main>
</template>

<style scoped>
.stock-detail { max-width: 72rem; margin-inline: auto; padding: 1.5rem; }
header { margin-block: 1.25rem; }
h1 { margin: 0 0 .25rem; font-size: clamp(1.7rem, 3vw, 2.4rem); }
.quote p { display: flex; flex-wrap: wrap; align-items: baseline; gap: .65rem; }
.quote strong { font-size: 1.6rem; }
.timestamp { font-size: .85rem; color: #4b5563; }
.chart-section { margin-block: 1.25rem; }
.controls { display: flex; flex-wrap: wrap; gap: .65rem 1rem; margin-bottom: .75rem; }
.controls div { display: flex; flex-wrap: wrap; gap: .25rem; }
button { padding: .35rem .7rem; border: 1px solid #aeb8c6; border-radius: .35rem; background: white; color: #172335; }
button[aria-pressed='true'] { background: #172335; color: white; border-color: #172335; }
</style>
