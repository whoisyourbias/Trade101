<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { getPopularStocks } from '@/api/stock'
import { ApiError } from '@/api/errors'
import type { PopularStockSnapshot } from '@/types/stock'

const showDevelopmentPrice = import.meta.env.DEV
const snapshot = ref<PopularStockSnapshot>()
const state = ref<'loading' | 'ready' | 'preparing' | 'failed'>('loading')
const checkedTime = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  dateStyle: 'medium',
  timeStyle: 'medium',
})

const won = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 2 })
const wonChange = new Intl.NumberFormat('ko-KR', {
  signDisplay: 'exceptZero',
  maximumFractionDigits: 2,
})
const rate = new Intl.NumberFormat('ko-KR', {
  signDisplay: 'exceptZero',
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
})
async function load() {
  state.value = 'loading'
  snapshot.value = undefined
  try {
    snapshot.value = await getPopularStocks()
    state.value = 'ready'
  } catch (error: unknown) {
    state.value =
      error instanceof ApiError && error.code === 'POPULAR_RANKING_NOT_READY'
        ? 'preparing'
        : 'failed'
  }
}

function formatNumber(value: number | null, formatter: Intl.NumberFormat, unit: string) {
  return value === null ? '—' : `${formatter.format(value)}${unit}`
}

function direction(value: number | null) {
  if (value === null || value === 0) return undefined
  return value > 0 ? 'gain' : 'loss'
}

onMounted(load)
</script>

<template>
  <main class="market">
    <h1>인기 종목</h1>
    <p v-if="state === 'loading'" role="status">인기 종목을 불러오는 중입니다.</p>
    <div v-else-if="state === 'preparing' || state === 'failed'" class="empty">
      <p role="status">
        {{
          state === 'preparing'
            ? '인기 종목을 준비하고 있습니다.'
            : '인기 종목 순위를 불러오지 못했습니다.'
        }}
      </p>
      <button type="button" @click="load">다시 시도</button>
    </div>
    <template v-else-if="snapshot">
      <p class="secondary">
        마지막 순위 확인
        <time :datetime="snapshot.rankedAt">{{
          checkedTime.format(new Date(snapshot.rankedAt))
        }}</time>
      </p>
      <div v-if="snapshot.rankingStatus === 'STALE'" class="empty">
        <p role="status">인기 종목 순위 갱신에 실패했습니다. 마지막 정상 순위를 표시합니다.</p>
        <button type="button" @click="load">다시 시도</button>
      </div>
      <p v-if="snapshot.items.length === 0" role="status">표시할 인기 종목이 없습니다.</p>
      <section v-else aria-label="인기 종목 순위">
        <div class="table-wrap" role="region" aria-label="인기 종목 표" tabindex="0">
          <table>
            <thead>
              <tr>
                <th scope="col">순위</th>
                <th scope="col">종목</th>
                <th scope="col" class="numeric">현재가</th>
                <th v-if="showDevelopmentPrice" scope="col" class="numeric">과거가 (개발용)</th>
                <th scope="col" class="numeric">전일 대비</th>
                <th scope="col" class="numeric">등락률</th>
                <th scope="col">마지막 시세 확인</th>
                <th v-if="showDevelopmentPrice" scope="col">순위 기준 일시 (개발용)</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="stock in snapshot.items" :key="stock.stockCode">
                <td>{{ stock.rank }}</td>
                <th scope="row">
                  {{ stock.stockName }}
                  <small class="secondary">{{ stock.stockCode }}</small>
                </th>
                <td
                  class="numeric"
                  :aria-label="stock.quoteStatus === 'PENDING' ? '첫 시세 대기' : undefined"
                >
                  {{ formatNumber(stock.currentPrice, won, '원') }}
                </td>
                <td v-if="showDevelopmentPrice" class="numeric">
                  {{ formatNumber(stock.referencePrice, won, '원') }}
                </td>
                <td class="numeric" :class="direction(stock.changeAmount)">
                  {{ formatNumber(stock.changeAmount, wonChange, '원') }}
                </td>
                <td class="numeric" :class="direction(stock.changeRatePercent)">
                  {{ formatNumber(stock.changeRatePercent, rate, '%') }}
                </td>
                <td>
                  <time v-if="stock.quoteCheckedAt" :datetime="stock.quoteCheckedAt">{{
                    checkedTime.format(new Date(stock.quoteCheckedAt))
                  }}</time
                  ><span v-else>—</span>
                </td>
                <td v-if="showDevelopmentPrice">
                  <time v-if="stock.referenceAt" :datetime="stock.referenceAt">{{
                    stock.referenceAt.replace('T', ' ')
                  }}</time
                  ><span v-else>—</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </main>
</template>

<style scoped>
.market {
  max-width: 72rem;
  margin: 0 auto;
}
.market h1 {
  margin: 0 0 1rem;
}
.table-wrap {
  overflow-x: auto;
  border: 1px solid #dce2e8;
  border-radius: 0.65rem;
}
table {
  width: 100%;
  border-collapse: collapse;
  font-variant-numeric: tabular-nums;
  text-align: left;
  white-space: nowrap;
}
thead {
  background: #f3f5f8;
}
th,
td {
  padding: 0.7rem 0.85rem;
}
tbody tr + tr {
  border-top: 1px solid #e6e9ed;
}
.numeric {
  text-align: right;
}
.gain {
  color: #a82732;
}
.loss {
  color: #1459a5;
}
.secondary {
  display: block;
  color: #536174;
}
.empty button {
  padding: 0.4rem 0.85rem;
}
</style>
