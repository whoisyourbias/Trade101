<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import type { ApiError } from '@/api/errors'
import type { BalancePage, Holding } from '@/types/account'
import { profitTone } from '@/utils/profitTone'
import { isStockCode } from '@/utils/stockCode'

const props = defineProps<{
  pages: BalancePage[]
  pending: boolean
  loadingNextPage: boolean
  stale: boolean
  nextPageError: ApiError | null
  loadFailed?: boolean
}>()
const emit = defineEmits<{ 'load-next': []; restart: [] }>()

const amount = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 20 })
const signed = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 20, signDisplay: 'exceptZero' })
const dateTime = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Seoul', dateStyle: 'short', timeStyle: 'short',
})

function format(value: number | null, unit: string, formatter = amount) {
  return value === null ? '확인 불가' : `${formatter.format(value)}${unit}`
}

type Column = {
  label: string
  value: (holding: Holding) => number | null
  unit: string
  signed?: true
}

const columns: Column[] = [
  { label: '평가손익', value: (holding) => holding.evaluationProfitLoss, unit: '원', signed: true },
  { label: '수익률', value: (holding) => holding.profitRatePercent, unit: '%', signed: true },
  { label: '보유수량', value: (holding) => holding.holdingQuantity, unit: '주' },
  { label: '매매가능수량', value: (holding) => holding.availableOrderQuantity, unit: '주' },
  { label: '매입가', value: (holding) => holding.purchasePrice, unit: '원' },
  { label: '현재가', value: (holding) => holding.currentPrice, unit: '원' },
  { label: '매입금액', value: (holding) => holding.purchaseAmount, unit: '원' },
  { label: '평가금액', value: (holding) => holding.evaluationAmount, unit: '원' },
]

function cellText(column: Column, holding: Holding) {
  return format(column.value(holding), column.unit, column.signed ? signed : amount)
}

function cellTone(column: Column, holding: Holding) {
  return column.signed ? profitTone(column.value(holding)) : undefined
}

const lastPage = computed(() => props.pages[props.pages.length - 1])
const holdingCount = computed(() => props.pages.reduce((count, page) => count + page.holdings.length, 0))
const reloadingFirstPage = computed(() => props.pending && !props.loadingNextPage)
const canLoadMore = computed(() => !!lastPage.value?.hasMore && !!lastPage.value.nextCursor
  && !props.stale && !props.nextPageError)
const empty = computed(() => !!lastPage.value && !lastPage.value.hasMore && !props.stale
  && !reloadingFirstPage.value && holdingCount.value === 0)
</script>

<template>
  <div class="holdings">
    <p v-if="stale && !nextPageError && pages.length > 0" role="status" data-testid="holdings-stale">
      이전 조회 결과입니다. 전체 새로고침으로 최신 잔고를 확인해 주세요.
    </p>
    <template v-if="pages.length === 0">
      <p v-if="pending" role="status" data-testid="holdings-loading">보유 종목을 조회하는 중입니다.</p>
      <p v-else-if="loadFailed" role="status" data-testid="holdings-failed">
        보유 종목을 불러오지 못했습니다. 계좌 요약에서 잔고를 다시 시도해 주세요.
      </p>
    </template>
    <p v-if="empty" data-testid="holdings-empty">보유 종목이 없습니다.</p>
    <div v-if="holdingCount > 0" class="table-scroll">
      <table data-testid="holdings-table">
        <thead>
          <tr>
            <th scope="col" class="stock">종목</th>
            <th v-for="column in columns" :key="column.label" scope="col">{{ column.label }}</th>
          </tr>
        </thead>
        <tbody v-for="(page, pageIndex) in pages" :key="pageIndex">
          <tr class="batch">
            <th scope="rowgroup" :colspan="columns.length + 1" data-testid="holdings-batch">
              {{ pageIndex + 1 }}번째 묶음 ·
              <time :datetime="page.queriedAt">{{ dateTime.format(new Date(page.queriedAt)) }} KST</time>
            </th>
          </tr>
          <tr v-for="(holding, index) in page.holdings" :key="index" data-testid="holding-row">
            <th scope="row" class="stock" data-label="종목" data-testid="holding-name">
              <RouterLink
                v-if="isStockCode(holding.stockCode)"
                :to="{ name: 'stock-detail', params: { stockCode: holding.stockCode } }"
                class="holding-title"
                :title="holding.stockName ?? undefined"
                data-testid="holding-link"
              >{{ holding.stockName ?? '종목명 확인 불가' }}</RouterLink>
              <span v-else class="holding-title" :title="holding.stockName ?? undefined">{{ holding.stockName ?? '종목명 확인 불가' }}</span>
              <span class="holding-code" data-testid="holding-code">{{ holding.stockCode ?? '확인 불가' }}</span>
            </th>
            <td
              v-for="column in columns"
              :key="column.label"
              :data-label="column.label"
              :class="cellTone(column, holding)"
            >
              {{ cellText(column, holding) }}
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="nextPageError">
      <p role="alert">{{ nextPageError.message }}</p>
      <button
        v-if="nextPageError.code !== 'INVALID_INPUT'"
        type="button"
        data-testid="retry-next"
        :disabled="pending"
        @click="emit('load-next')"
      >
        이어서 다시 시도
      </button>
      <button type="button" data-testid="restart-holdings" :disabled="pending" @click="emit('restart')">
        처음부터 다시 조회
      </button>
    </div>
    <button v-if="canLoadMore" type="button" data-testid="load-more" :disabled="pending" @click="emit('load-next')">
      더 보기
    </button>
    <p v-if="holdingCount > 0" id="holdings-quantity-note" class="note" data-testid="holdings-quantity-note">
      매매가능수량은 조회 시점 기준 참고값이며 실제 주문 가능 여부는 주문 결과로 확인됩니다.
    </p>
  </div>
</template>

<style scoped>
.table-scroll {
  overflow-x: auto;
  contain: inline-size;
  margin: 1rem 0 0.5rem;
}

table {
  width: 100%;
  border-collapse: collapse;
}

th,
td {
  padding: 0.5rem;
  border-bottom: 1px solid var(--line);
  text-align: right;
  white-space: nowrap;
}

td {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.stock {
  text-align: left;
}

.holding-title {
  display: block;
  max-width: 12rem;
  overflow: hidden;
  text-overflow: ellipsis;
  font-weight: 600;
}

.holding-code {
  display: block;
  font-size: 0.8rem;
  font-weight: 400;
  color: var(--muted);
}

.batch th {
  padding-top: 1rem;
  font-size: 0.875rem;
  font-weight: 600;
  text-align: left;
}

.note {
  font-size: 0.875rem;
}

@media (min-width: 48.0625rem) {
  thead th {
    font-size: 0.85rem;
    font-weight: 400;
    color: var(--muted);
  }

  .stock {
    position: sticky;
    left: 0;
    z-index: 1;
    background: white;
    box-shadow: inset -1px 0 0 var(--line);
  }
}

@media (max-width: 48rem) {
  thead {
    position: absolute;
    width: 1px;
    height: 1px;
    overflow: hidden;
    clip-path: inset(50%);
  }

  table,
  tbody,
  tr,
  td {
    display: block;
  }

  tr.batch,
  tr.batch th {
    display: block;
    padding: 0.5rem 0 0.25rem;
    border: 0;
  }

  tr {
    margin-bottom: 0.75rem;
    padding: 0.5rem 0.75rem;
    border: 1px solid currentColor;
    border-radius: 0.5rem;
  }

  th.stock {
    display: block;
    padding: 0.25rem 0;
    border-bottom: 0;
    white-space: normal;
  }

  .holding-title {
    max-width: none;
  }

  td {
    display: flex;
    justify-content: space-between;
    gap: 1rem;
    padding: 0.25rem 0;
    border-bottom: 0;
    text-align: right;
    white-space: normal;
  }

  td::before {
    content: attr(data-label);
    font-weight: 600;
    text-align: left;
  }
}
</style>
