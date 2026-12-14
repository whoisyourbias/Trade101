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
const expanded = ref(false)
const distribution = computed(() => {
  const counts = { gain: 0, flat: 0, loss: 0, unknown: 0 }
  for (const { changeAmount } of snapshot.value?.items ?? []) {
    counts[changeAmount === null ? 'unknown' : (direction(changeAmount) ?? 'flat')]++
  }
  return counts
})
const categories = { gain: '상승', flat: '보합', loss: '하락', unknown: '미확인' }
</script>

<template>
  <main class="market">
    <header>
      <h1>
        인기 종목 <small v-if="snapshot?.items.length">{{ snapshot.items.length }}</small>
      </h1>
      <span class="secondary">국내주식 · {{ session }}</span>
      <div v-if="snapshot" class="updated">
        마지막 순위 확인
        <time :datetime="snapshot.rankedAt">{{
          checkedTime.format(new Date(snapshot.rankedAt))
        }}</time>
        <button type="button" aria-label="순위 새로고침" @click="load">
          <svg
            width="18"
            height="18"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            aria-hidden="true"
          >
            <path d="M21 4v6h-6M20 10a8 8 0 1 0 0 5" />
          </svg>
        </button>
      </div>
      <div class="stream" aria-live="polite">
        <span class="signal" :class="{ online: connection === '스트림 연결됨' }">{{
          connection
        }}</span
        ><button v-if="stopped" type="button" class="retry-stream" @click="retry">다시 시도</button>
      </div>
    </header>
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
      <div v-if="snapshot.rankingStatus === 'STALE'" class="empty">
        <p role="status">인기 종목 순위 갱신에 실패했습니다. 확인된 순위를 표시합니다.</p>
        <button type="button" @click="load">다시 시도</button>
      </div>
      <p v-if="snapshot.items.length === 0" role="status">표시할 인기 종목이 없습니다.</p>
      <section v-else aria-label="인기 종목 순위" class="surface" :class="{ expanded }">
        <div class="summary">
          <div class="legend">
            <template v-for="(label, key) in categories" :key="key">
              <span v-if="key !== 'unknown' || distribution.unknown" :class="key"
                >{{ label }} <b>{{ distribution[key] }}</b></span
              >
            </template>
          </div>
          <div class="balance" aria-hidden="true">
            <template v-for="(count, key) in distribution" :key="key"
              ><i v-if="count" :class="key" :style="{ flex: count }"></i
            ></template>
          </div>
          <button
            :class="{ mobileOnly: !showDevelopmentPrice }"
            :aria-pressed="expanded"
            @click="expanded = !expanded"
          >
            상세 정보 {{ expanded ? '접기' : '보기' }}
          </button>
        </div>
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
        <div class="table-wrap" role="region" aria-label="인기 종목 표" tabindex="0">
          <p v-if="!rows.length" class="no-results">조건에 맞는 종목이 없습니다.</p>
          <table v-else>
            <thead>
              <tr>
                <th scope="col">순위</th>
                <th scope="col">종목</th>
                <th scope="col" class="numeric">현재가</th>
                <th v-if="showDevelopmentPrice" scope="col" class="numeric dev">과거가 (개발용)</th>
                <th scope="col" class="numeric">전일 대비</th>
                <th scope="col" class="numeric">등락률</th>
                <th class="time" scope="col">마지막 시세 확인</th>
                <th v-if="showDevelopmentPrice" scope="col" class="dev">순위 기준 일시 (개발용)</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="stock in rows" :key="stock.stockCode">
                <td class="rank">{{ stock.rank }}</td>
                <th scope="row">
                  <RouterLink
                    :to="{ name: 'stock-detail', params: { stockCode: stock.stockCode } }"
                    >{{ stock.stockName }}</RouterLink
                  >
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
                <td v-if="showDevelopmentPrice" class="numeric dev">
                  {{ formatNumber(stock.referencePrice, won, '원') }}
                </td>
                <td class="numeric" :class="direction(stock.changeAmount)">
                  {{ formatNumber(stock.changeAmount, wonChange, '원') }}
                </td>
                <td class="numeric rate" :class="direction(stock.changeRatePercent)">
                  <span>{{ formatNumber(stock.changeRatePercent, rate, '%') }}</span>
                </td>
                <td class="time">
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
                <td class="dev" v-if="showDevelopmentPrice">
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
header,
.updated,
.summary,
.balance,
.legend {
  display: flex;
  align-items: center;
  gap: 0.65rem;
}
header,
.summary {
  justify-content: space-between;
  flex-wrap: wrap;
}
header {
  margin-bottom: 1.3rem;
}
h1 small {
  color: var(--accent);
  font-size: 0.8em;
}
.updated,
.time,
.secondary,
.dev {
  color: var(--muted);
  font-size: 0.82rem;
}
.updated button {
  padding: 0.45rem;
  display: grid;
}
.summary {
  padding: 1.25rem 2rem;
  gap: 1.5rem;
}
.summary button {
  font-size: 0.79rem;
  color: var(--muted);
}
.legend {
  gap: 1rem;
  font-size: 0.9rem;
}
.legend b {
  font-size: 1.08rem;
  margin-left: 0.2rem;
}
.flat {
  color: var(--muted);
}
.unknown {
  color: #84879a;
}
.balance {
  flex: 1;
  gap: 3px;
  height: 8px;
  border-radius: 4px;
  overflow: hidden;
}
.balance i {
  background: currentColor;
  height: 100%;
}
.balance .unknown {
  color: #d8dae6;
}
.surface {
  overflow: hidden;
}
.table-wrap {
  overflow: auto;
}
table {
  width: 100%;
  border-collapse: collapse;
  text-align: left;
  white-space: nowrap;
}
thead {
  color: var(--muted);
  font-size: 0.84rem;
  background: #f7f8fc;
}
th,
td {
  padding: 0.85rem 1rem;
}
tr {
  border-top: 1px solid #eceef5;
}
tbody tr:hover {
  background: #faf9ff;
}
th:first-child,
.rank {
  width: 9%;
  text-align: center;
  color: var(--muted);
}
tbody tr:nth-child(-n + 3) .rank {
  color: var(--accent);
  font-weight: 700;
}
.secondary {
  display: block;
  font-weight: 400;
  font-size: 0.78rem;
  letter-spacing: 0.02em;
}
.numeric,
.time {
  text-align: right;
}
.time {
  padding-right: 2rem;
}
.price,
.rate {
  font-weight: 700;
}
.rate {
  width: 14%;
}
.rate.gain span,
.rate.loss span {
  background: color-mix(in srgb, currentColor 7%, white);
  display: inline-block;
  min-width: min(6rem, 100%);
  padding-inline: 0.4rem;
  border-radius: 6px;
  line-height: 2;
  text-align: center;
}
.surface:not(.expanded) .dev {
  display: none;
}
.empty,
main > p {
  text-align: center;
  background: white;
  border-radius: 12px;
  padding: 2rem;
  margin-bottom: 1rem;
}
.empty button {
  margin-top: 1rem;
}
@media (max-width: 940px) {
  .summary {
    padding: 1rem;
    gap: 0.7rem;
  }
  .balance {
    order: 3;
    flex-basis: 100%;
  }
  th,
  td,
  .time {
    padding: 0.7rem 0.5rem;
  }
  table {
    font-size: 0.9rem;
  }
  .time {
    white-space: normal;
    width: 9rem;
  }
}
.mobileOnly {
  display: none;
}
@media (max-width: 680px) {
  .mobileOnly {
    display: block;
  }
  .updated {
    gap: 0.4rem;
    font-size: 0.76rem;
  }
  .legend {
    gap: 0.6rem;
    font-size: 0.8rem;
  }
  .summary button {
    font-size: 0.72rem;
    padding: 0.4rem;
  }
  .summary {
    padding: 0.8rem;
  }
  th,
  td {
    padding: 0.65rem 0.25rem;
  }
  th[scope='row'] {
    white-space: normal;
    min-width: 4rem;
  }
  table,
  thead {
    font-size: clamp(0.72rem, 3.3vw, 0.9rem);
  }
  .secondary {
    font-size: 0.7rem;
  }
  .rate {
    min-width: 4rem;
  }
  .time {
    min-width: 8rem;
  }
  .surface:not(.expanded) .time {
    display: none;
  }
}
@media (max-width: 360px) {
  th,
  td {
    padding-inline: 0.12rem;
  }
  .rate.gain span,
  .rate.loss span {
    padding-inline: 0.15rem;
  }
}
.tools,
.filters,
.stream {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.5rem;
}
.tools {
  justify-content: space-between;
  padding: 0.75rem 1rem;
}
.tools input {
  padding: 0.5rem 0.7rem;
}
.filters [aria-pressed='true'] {
  color: var(--accent);
  background: var(--tint);
}
.stream,
.lag {
  color: var(--muted);
  font-size: 0.82rem;
}
.signal.online {
  color: var(--accent);
}
.trade-date {
  display: block;
}
.price.flash-up {
  background: #ffdadf;
}
.price.flash-down {
  background: #d5e8ff;
}
.no-results {
  padding: 1rem;
  text-align: center;
}
</style>
