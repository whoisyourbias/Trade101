<script setup lang="ts">
import { computed, ref } from 'vue'
import type { PopularStock } from '@/types/stock'
import { useHomeQuotes } from './useHomeQuotes'
const { snapshot, state, connection, delayed, flashes, load, session, stopped, retry } =
  useHomeQuotes()
const showDevelopmentPrice = import.meta.env.DEV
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
const filters = ['전체', '상승', '보합', '하락'] as const
type Filter = (typeof filters)[number]
const filter = ref<Filter>('전체')
const search = ref('')
function matches(stock: PopularStock, key: Filter) {
  const change = stock.changeAmount
  return (
    key === '전체' ||
    (change !== null && key === (change > 0 ? '상승' : change < 0 ? '하락' : '보합'))
  )
}
const rows = computed(() =>
  (snapshot.value?.items ?? []).filter(
    (stock) =>
      matches(stock, filter.value) &&
      (stock.stockName.toLowerCase().includes(search.value.trim().toLowerCase()) ||
        stock.stockCode.includes(search.value.trim())),
  ),
)

function formatNumber(value: number | null, formatter: Intl.NumberFormat, unit: string) {
  return value === null ? '—' : `${formatter.format(value)}${unit}`
}

function direction(value: number | null) {
  if (value === null || value === 0) return undefined
  return value > 0 ? 'gain' : 'loss'
}
</script>

<template>
  <main class="market">
    <div class="heading">
      <div>
        <small>국내주식 · {{ session }}</small>
        <h1>인기 종목</h1>
      </div>
      <div class="stream" aria-live="polite">
        <span class="signal" :class="{ online: connection === '스트림 연결됨' }">{{
          connection
        }}</span
        ><button v-if="stopped" type="button" class="retry-stream" @click="retry">다시 시도</button>
      </div>
    </div>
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
      <div class="tools">
        <div class="filters">
          <button
            v-for="key in filters"
            :key="key"
            :aria-pressed="filter === key"
            @click="filter = key"
          >
            {{ key }} <b>{{ snapshot.items.filter((item) => matches(item, key)).length }}</b>
          </button>
        </div>
        <input
          v-model="search"
          type="search"
          aria-label="종목 검색"
          placeholder="종목명 또는 코드 검색"
        />
      </div>
      <p class="secondary">
        마지막 순위 확인
        <time :datetime="snapshot.rankedAt">{{
          checkedTime.format(new Date(snapshot.rankedAt))
        }}</time>
      </p>
      <div v-if="snapshot.rankingStatus === 'STALE'" class="empty">
        <p role="status">인기 종목 순위 갱신에 실패했습니다. 확인된 순위를 표시합니다.</p>
        <button type="button" @click="load">다시 시도</button>
      </div>
      <p v-if="snapshot.items.length === 0" role="status">표시할 인기 종목이 없습니다.</p>
      <section v-else aria-label="인기 종목 순위">
        <div class="table-wrap" role="region" aria-label="인기 종목 표" tabindex="0">
          <p v-if="!rows.length">조건에 맞는 종목이 없습니다.</p>
          <table v-else>
            <thead>
              <tr>
                <th scope="col">순위</th>
                <th scope="col">종목</th>
                <th scope="col" class="numeric">현재가</th>
                <th v-if="showDevelopmentPrice" scope="col" class="numeric">과거가 (개발용)</th>
                <th scope="col" class="numeric">전일 대비</th>
                <th scope="col" class="numeric">등락률</th>
                <th scope="col">시세 확인</th>
                <th v-if="showDevelopmentPrice" scope="col">순위 기준 일시 (개발용)</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="stock in rows" :key="stock.stockCode">
                <td>{{ stock.rank }}</td>
                <th scope="row">
                  <RouterLink :to="{ name: 'stock-detail', params: { stockCode: stock.stockCode } }">{{ stock.stockName }}</RouterLink>
                  <small class="secondary">{{ stock.stockCode }}</small>
                  <small v-if="delayed.has(stock.stockCode)" class="lag">갱신 지연</small>
                </th>
                <td
                  class="numeric price"
                  :class="[direction(stock.changeAmount), flashes.get(stock.stockCode)]"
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
                  <time
                    v-if="stock.quoteCheckedAt"
                    :title="checkedTime.format(new Date(stock.quoteCheckedAt))"
                    :datetime="stock.quoteCheckedAt"
                    ><span v-if="session === '장 마감'" class="trade-date"
                      >{{
                        new Date(stock.quoteCheckedAt).toLocaleDateString('sv-SE', {
                          timeZone: 'Asia/Seoul',
                        })
                      }} </span
                    >{{
                      new Date(stock.quoteCheckedAt).toLocaleTimeString('en-GB', {
                        timeZone: 'Asia/Seoul',
                        hour12: false,
                      })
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
.stream {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  text-align: right;
  max-width: 52%;
  gap: 4px;
}
.retry-stream {
  font-size: 12px;
  padding: 4px 8px;
}
.trade-date {
  display: block;
}

.lag {
  color: #905000;
  font-size: 11px;
}
.price.flash-up {
  background: #ffdadf;
}
.price.flash-down {
  background: #d5e8ff;
}
.price.flash-up.gain,
.price.flash-down.gain {
  color: #a30d23;
}
.price.flash-up.loss,
.price.flash-down.loss {
  color: #104296;
}

.market {
  max-width: 1120px;
  margin: auto;
  color: #201e35;
  font-variant-numeric: tabular-nums;
}
.heading,
.tools,
.filters {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.heading {
  padding: 20px 0 16px;
  border-bottom: 2px solid #5936ad;
}
.heading small {
  color: #6436b7;
  font-weight: 700;
}
h1 {
  margin: 4px 0 0;
  font-size: 25px;
  letter-spacing: -1px;
}
.signal {
  font-size: 12px;
  color: #605a75;
}
.signal:before {
  content: '';
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #da8716;
  margin-right: 6px;
}
.online:before {
  background: #009572;
}
.tools {
  gap: 12px;
  flex-wrap: wrap;
  margin-top: 16px;
}
button,
input {
  font: inherit;
  color: inherit;
  border: 1px solid #dedce9;
  background: white;
  padding: 9px 12px;
  border-radius: 6px;
  font-size: 14px;
}
button {
  cursor: pointer;
}
.filters {
  gap: 4px;
}
.filters button {
  border-color: transparent;
}
.filters [aria-pressed='true'] {
  background: #f1edff;
  color: #5527a6;
  font-weight: 700;
}
.filters button:nth-child(2) b,
.gain {
  color: #d5233d;
}
.filters button:nth-child(4) b,
.loss {
  color: #155ac6;
}
.secondary {
  font-size: 12px;
  color: #69667c;
}
p.secondary {
  text-align: right;
}
.empty {
  padding: 16px;
  background: #f7f6fb;
}
table {
  border-collapse: collapse;
  width: 100%;
  text-align: left;
  font-size: 14px;
}
thead {
  background: #f3f4f8;
  color: #56546a;
  font-size: 13px;
}
td,
th {
  padding: 10px;
  border-bottom: 1px solid #e7e7ef;
}
thead th {
  font-weight: 500;
}
tbody tr:hover {
  background: #faf9ff;
}
th small {
  display: block;
  font-weight: 400;
  margin-top: 3px;
}
.numeric {
  text-align: right;
  white-space: nowrap;
}
.price {
  font-weight: 700;
  font-size: 16px;
}
tr > :first-child {
  text-align: center;
  color: #706989;
  width: 42px;
}
tr > :last-child,
td:has(time) {
  color: #686579;
  font-size: 12px;
  text-align: right;
}
@media (max-width: 960px) {
  tr:has(> :nth-child(8)) > :is(:nth-child(4), :nth-child(8)) {
    display: none;
  }
}
@media (max-width: 680px) {
  .filters,
  input {
    width: 100%;
  }
  .filters button {
    padding: 8px 6px;
    font-size: 13px;
  }
  .tools {
    gap: 8px;
  }
  thead {
    display: none;
  }
  table,
  tbody {
    display: block;
  }
  tr {
    display: grid;
    grid-template-columns: 24px minmax(0, 1fr) auto auto;
    grid-template-rows: auto auto;
    align-items: center;
    column-gap: 8px;
    padding: 10px 0;
    border-bottom: 1px solid #e7e7ef;
  }
  td,
  th {
    padding: 0;
    border: 0;
    font-size: 13px;
  }
  tr > :first-child {
    width: auto;
    grid-row: 1/3;
  }
  th {
    grid-row: 1/3;
    overflow-wrap: anywhere;
    text-align: left;
  }
  .price {
    grid-column: 3;
    grid-row: 1;
    font-size: 15px;
  }
  td:nth-last-child(1),
  td:has(time),
  tr:has(> :nth-child(8)) > :nth-child(7) {
    grid-column: 3;
    grid-row: 2;
    text-align: right;
    font-size: 11px;
    color: #706989;
  }
  td.numeric:not(.price) {
    grid-column: 4;
    min-width: 66px;
  }
}
</style>
