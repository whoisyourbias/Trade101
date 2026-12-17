<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import type { ApiError } from '@/api/errors'
import type { BalancePage, Holding } from '@/types/account'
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

const columns: { label: string; value: (holding: Holding) => string; link?: true }[] = [
  { label: '종목명', value: (holding) => holding.stockName ?? '확인 불가', link: true },
  { label: '종목코드', value: (holding) => holding.stockCode ?? '확인 불가' },
  { label: '보유수량', value: (holding) => format(holding.holdingQuantity, '주') },
  { label: '매매가능수량', value: (holding) => format(holding.availableOrderQuantity, '주') },
  { label: '매입가', value: (holding) => format(holding.purchasePrice, '원') },
  { label: '현재가', value: (holding) => format(holding.currentPrice, '원') },
  { label: '매입금액', value: (holding) => format(holding.purchaseAmount, '원') },
  { label: '평가금액', value: (holding) => format(holding.evaluationAmount, '원') },
  { label: '평가손익', value: (holding) => format(holding.evaluationProfitLoss, '원', signed) },
  { label: '수익률', value: (holding) => format(holding.profitRatePercent, '%', signed) },
]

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
    <table v-if="holdingCount > 0" data-testid="holdings-table">
      <thead>
        <tr>
          <th v-for="column in columns" :key="column.label" scope="col">{{ column.label }}</th>
        </tr>
      </thead>
      <tbody v-for="(page, pageIndex) in pages" :key="pageIndex">
        <tr class="batch">
          <th scope="rowgroup" :colspan="columns.length" data-testid="holdings-batch">
            {{ pageIndex + 1 }}번째 묶음 ·
            <time :datetime="page.queriedAt">{{ dateTime.format(new Date(page.queriedAt)) }} KST</time>
          </th>
        </tr>
        <tr v-for="(holding, index) in page.holdings" :key="index" data-testid="holding-row">
          <td v-for="column in columns" :key="column.label" :data-label="column.label">
            <RouterLink
              v-if="column.link && isStockCode(holding.stockCode)"
              :to="{ name: 'stock-detail', params: { stockCode: holding.stockCode } }"
              data-testid="holding-link"
            >
              {{ column.value(holding) }}
            </RouterLink>
            <template v-else>{{ column.value(holding) }}</template>
          </td>
        </tr>
      </tbody>
    </table>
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
    <p v-if="holdingCount > 0" class="note">
      매매가능수량은 조회 시점 기준 참고값이며 실제 주문 가능 여부는 주문 결과로 확인됩니다.
    </p>
  </div>
</template>

<style scoped>
.holdings {
  overflow-x: auto;
  contain: inline-size;
}

table {
  width: 100%;
  border-collapse: collapse;
  margin: 1rem 0 0.5rem;
}

th,
td {
  padding: 0.5rem;
  border-bottom: 1px solid currentColor;
  text-align: right;
  white-space: nowrap;
}

th:first-child,
td:first-child,
th:nth-child(2),
td:nth-child(2) {
  text-align: left;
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

  td,
  td:first-child,
  td:nth-child(2) {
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
