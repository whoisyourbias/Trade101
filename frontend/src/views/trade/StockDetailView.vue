<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useStockDetailStore } from '@/stores/stockDetail'
import { periods, type ChartDates, type ChartMode, type Interval } from '@/types/stockDetail'
import { koreanToday, subtractMonths } from '@/utils/stockChartDates'
import StockDetailChart from './StockDetailChart.vue'

const route = useRoute()
const detail = useStockDetailStore()
const interval = ref<Interval>('DAY')
const range = ref(1)
const today = ref(koreanToday())
const startDate = ref(subtractMonths(today.value, range.value))
const endDate = ref(today.value)
const selectedDates = ref<ChartDates>()
const dateError = ref('')

function setMonths(months: number) {
  today.value = koreanToday()
  dateError.value = ''
  selectedDates.value = undefined
  range.value = months
  endDate.value = today.value
  startDate.value = subtractMonths(endDate.value, months)
}

function applyDates() {
  today.value = koreanToday()
  dateError.value = ''
  if (!startDate.value || !endDate.value) {
    dateError.value = '시작일과 종료일을 모두 입력해 주세요.'
  } else if (startDate.value > endDate.value) {
    dateError.value = '종료일은 시작일과 같거나 이후여야 합니다.'
  } else if (endDate.value > today.value || startDate.value < subtractMonths(endDate.value, 120)) {
    dateError.value = '오늘까지의 날짜를 최대 10년 범위로 선택해 주세요.'
  } else {
    selectedDates.value = { startDate: startDate.value, endDate: endDate.value }
  }
}
const mode = ref<ChartMode>('candles')
const stockCode = computed(() => String(route.params.stockCode ?? ''))
const valid = computed(() => /^[0-9A-Z]{6}$/.test(stockCode.value))
const labels = { LIVE: '실시간', SECOND: '1초봉', MINUTE: '1분봉', HOUR: '1시간봉', DAY: '일봉', WEEK: '주봉', MONTH: '월봉' }
const displayTime = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'medium', timeZone: 'Asia/Seoul' })
const number = new Intl.NumberFormat('ko-KR')
const signed = new Intl.NumberFormat('ko-KR', { signDisplay: 'exceptZero', maximumFractionDigits: 2 })

function selectInterval(next: Interval) {
  if (interval.value === next) return
  if (next === 'LIVE') mode.value = 'line'
  const presets = periods[next]
  const firstPreset = presets[0]
  if (!selectedDates.value && firstPreset !== undefined && !presets.includes(range.value)) {
    setMonths(firstPreset)
  }
  interval.value = next
  dateError.value = ''
}

watch([stockCode, interval, range, selectedDates], () => {
  if (!valid.value) {
    detail.stop()
    return
  }
  const dates = periods[interval.value].length ? selectedDates.value : undefined
  detail.setChoice({ stockCode: stockCode.value, interval: interval.value, rangeMonths: range.value, ...dates })
}, { immediate: true })
onUnmounted(detail.stop)

function value(amount: number | null | undefined, unit: string, withSign = false) {
  return amount == null ? '확인 불가' : (withSign ? signed : number).format(amount) + unit
}
</script>

<template>
  <main class="stock-detail">
    <RouterLink :to="{ name: 'home' }" class="back">‹ 인기 종목으로 돌아가기</RouterLink>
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
          <p v-if="detail.quote" :class="{ gain: (detail.quote.changeAmount ?? 0) > 0, loss: (detail.quote.changeAmount ?? 0) < 0 }">
            <strong>{{ value(detail.quote.currentPrice, '원') }}</strong>
            <span>전 거래일 대비 {{ value(detail.quote.changeAmount, '원', true) }} ({{ value(detail.quote.changeRatePercent, '%', true) }})</span>
          </p>
          <p v-if="detail.quote" class="timestamp">
            {{ detail.quote.kind === 'UPDATE' ? 'KRX 체결 확인' : '키움 시세 조회' }} <time :datetime="detail.quote.observedAt">{{ displayTime.format(new Date(detail.quote.observedAt)) }}</time>
          </p>
          <p v-if="detail.quoteState === 'LOADING'" role="status">시세 불러오는 중</p>
          <p v-if="detail.quoteState === 'INTERRUPTED'" role="status">시세 갱신 중단 · 재연결 중</p>
          <p v-if="detail.quoteState === 'TEMPORARY_FAILURE'" role="status">현재가를 확인할 수 없습니다.</p>
        </section>
        <section aria-label="가격 차트" class="chart-section surface">
          <div class="controls">
            <div role="group" class="interval" aria-label="봉 주기">
              <button v-for="(label, key) in labels" :key="key" type="button"
                :aria-pressed="interval === key" @click="selectInterval(key)">{{ label }}</button>
            </div>
            <div role="group" class="mode" aria-label="차트 보기">
              <button type="button" :aria-pressed="mode === 'candles'" @click="mode = 'candles'">캔들</button>
              <button type="button" :aria-pressed="mode === 'line'" @click="mode = 'line'">종가 선</button>
            </div>
            <div v-if="periods[interval].length" role="group" aria-label="조회 기간">
              <button v-for="months in periods[interval]" :key="months" type="button"
                :aria-pressed="!selectedDates && range === months" @click="setMonths(months)">{{ months }}개월</button>
            </div>
            <form v-if="periods[interval].length" aria-label="차트 조회 날짜" novalidate @submit.prevent="applyDates">
              <label for="stock-detail-start">시작일</label>
              <input id="stock-detail-start" v-model="startDate" type="date" required
                :min="subtractMonths(endDate || today, 120)" :max="endDate || today" :aria-invalid="Boolean(dateError)" />
              <label for="stock-detail-end">종료일</label>
              <input id="stock-detail-end" v-model="endDate" type="date" required
                :min="startDate" :max="today" :aria-invalid="Boolean(dateError)" />
              <button type="submit">적용</button>
              <span v-if="dateError" class="date-error" role="alert">{{ dateError }}</span>
            </form>
          </div>
          <StockDetailChart :bars="detail.bars" :mode="mode" :fit-revision="detail.fitRevision"
            :aria-busy="detail.chartState === 'LOADING'" @request-history="detail.loadEarlier" />
          <p v-if="detail.historyState === 'loading'" role="status">과거 차트 불러오는 중</p>
          <button v-if="detail.historyState === 'error'" type="button" @click="detail.loadEarlier">과거 차트 다시 시도</button>
          <p v-if="detail.historyState === 'end'" role="status">추가로 조회된 과거 데이터가 없습니다.</p>
          <p v-if="!periods[interval].length && detail.bars.length" class="timestamp">최근 최대 192개 구간</p>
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
.back,.timestamp,header span { color:var(--muted); font-size:.87rem; }
header,.quote,.quote p,.controls,.controls div,form { display:flex; align-items:center; flex-wrap:wrap; gap:.65rem; }
header { margin:.9rem 0 .25rem; }
.quote { justify-content:space-between; margin-bottom:1.3rem; }
.quote strong { font-size:clamp(1.7rem,4vw,2.2rem); letter-spacing:-.04em; }
.quote span { font-weight:600; }
.chart-section { padding:clamp(.8rem,2vw,1.6rem); margin-bottom:1rem; }
.controls { border-bottom:1px solid var(--line); padding-bottom:1rem; margin-bottom:1rem; }
.controls div { gap:.2rem; }
.controls .interval { gap:4px; }
.controls button { padding:.48rem .72rem; }
.controls div button { color:var(--muted); background:transparent; border:1px solid transparent; }
.controls button:hover { color:var(--accent); background:var(--tint); }
.controls div button[aria-pressed=true] { background:var(--tint); color:var(--accent); }
.controls .interval button[aria-pressed=true],form button { background:var(--accent); color:white; }
.controls .mode { margin-left:auto; background:#f3f4f8; border-radius:10px; padding:3px; }
.controls .mode button[aria-pressed=true] { color:var(--ink); background:white; box-shadow:0 1px 4px #161d401a; }
.controls div[aria-label="조회 기간"] { margin-right:auto; }
form { font-size:.82rem; color:var(--muted); }
input { padding:.45rem; color:var(--ink); }
.date-error { flex-basis:100%; }
.chart-section p { margin-top:.7rem; color:var(--muted); font-size:.82rem; }
@media(min-width:980px) {
 .controls { display:grid; grid-template-columns:1fr auto; }
 .controls form { grid-column:1 / -1; grid-row:2; justify-self:end; }
 .controls div[aria-label="조회 기간"] { grid-column:1; grid-row:2; z-index:1; }
}
@media(max-width:979px) {
 .controls form { flex-basis:100%; }
}
@media(max-width:740px) {
 .controls button { font-size:clamp(.72rem,3vw,.86rem); padding:.5rem .3rem; }
 .controls div[aria-label="조회 기간"] { flex-basis:100%; }
 form { order:2; display:grid; grid-template-columns:1fr 1fr auto; gap:.25rem; }
 input,form button { grid-row:2; width:100%; }
 input { font-size:.75rem; padding:.35rem .1rem; }
 .date-error { grid-column:1 / -1; }
 .quote { gap:.25rem; }
 .quote span { font-size:.84rem; }
}
@media(max-width:559px) {
 .controls .interval { flex-basis:100%; }
 .controls .mode { order:1; }
 .controls div[aria-label="조회 기간"] { flex-basis:auto; }
}
</style>
