<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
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
const router = useRouter()

const amount = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 20 })
const signed = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 20, signDisplay: 'exceptZero' })
const dateTime = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Seoul', dateStyle: 'short', timeStyle: 'short',
})

function format(value: number, unit: string, formatter = amount) {
  return `${formatter.format(value)}${unit}`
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
  const value = column.value(holding)
  return value === null ? null : format(value, column.unit, column.signed ? signed : amount)
}

function hasMissing(holding: Holding) {
  return holding.stockName === null || holding.stockCode === null
    || columns.some((column) => column.value(holding) === null)
}

/** 행의 빈 곳을 누르면 상세로 이동한다. 링크 클릭과 텍스트 선택은 그대로 둔다. */
function openDetail(holding: Holding, event: MouseEvent) {
  if (!isStockCode(holding.stockCode)) return
  if ((event.target as Element | null)?.closest('a')) return
  if (window.getSelection()?.toString()) return
  void router.push({ name: 'stock-detail', params: { stockCode: holding.stockCode } })
}

function quantityLimited(column: Column, holding: Holding) {
  return column.label === '매매가능수량' && holding.holdingQuantity !== null
    && holding.availableOrderQuantity !== null && holding.availableOrderQuantity < holding.holdingQuantity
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
            <th
              v-for="column in columns"
              :key="column.label"
              scope="col"
              :aria-describedby="column.label === '매매가능수량' ? 'holdings-quantity-note' : undefined"
            >{{ column.label }}<span v-if="column.label === '매매가능수량'" aria-hidden="true" class="mark">*</span></th>
          </tr>
        </thead>
        <tbody v-for="(page, pageIndex) in pages" :key="pageIndex">
          <tr v-if="pageIndex > 0" class="batch">
            <th scope="rowgroup" :colspan="columns.length + 1" data-testid="holdings-batch">
              <span class="batch-label">추가 조회 {{ pageIndex }} · <time :datetime="page.queriedAt">{{ dateTime.format(new Date(page.queriedAt)) }}</time> KST</span>
            </th>
          </tr>
          <tr
            v-for="(holding, index) in page.holdings"
            :key="index"
            :class="{ navigable: isStockCode(holding.stockCode) }"
            data-testid="holding-row"
            @click="openDetail(holding, $event)"
          >
            <th scope="row" class="stock" data-label="종목" data-testid="holding-name">
              <RouterLink
                v-if="isStockCode(holding.stockCode)"
                :to="{ name: 'stock-detail', params: { stockCode: holding.stockCode } }"
                class="holding-title"
                :title="holding.stockName ?? undefined"
                data-testid="holding-link"
              >{{ holding.stockName ?? '종목명 확인 불가' }}</RouterLink>
              <span v-else class="holding-title" :title="holding.stockName ?? undefined">{{ holding.stockName ?? '종목명 확인 불가' }}</span>
              <span class="holding-code" data-testid="holding-code">
                <template v-if="holding.stockCode !== null">{{ holding.stockCode }}</template>
                <template v-else><span aria-hidden="true">—</span><span class="sr-only">확인 불가</span></template>
              </span>
              <p v-if="hasMissing(holding)" class="holding-partial" data-testid="holding-partial">일부 정보를 확인할 수 없습니다</p>
            </th>
            <td
              v-for="column in columns"
              :key="column.label"
              :data-label="column.label"
              :class="[cellTone(column, holding), { profit: column.signed }]"
              :data-testid="quantityLimited(column, holding) ? 'quantity-limited' : undefined"
              :aria-describedby="quantityLimited(column, holding) ? 'holdings-quantity-note' : undefined"
            >
              <span class="value">
                <template v-if="cellText(column, holding) === null"><span aria-hidden="true">—</span><span class="sr-only">확인 불가</span></template>
                <template v-else>{{ cellText(column, holding) }}<template v-if="quantityLimited(column, holding)"><span aria-hidden="true" class="mark">*</span><span class="sr-only">(참고값)</span></template></template>
              </span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="nextPageError" class="next-failed">
      <p role="alert">{{ nextPageError.message }}</p>
      <div class="actions">
        <button
          v-if="nextPageError.code !== 'INVALID_INPUT'"
          type="button"
          class="primary"
          data-testid="retry-next"
          :disabled="pending"
          @click="emit('load-next')"
        >
          이어서 다시 시도
        </button>
        <button
          type="button"
          :class="{ primary: nextPageError.code === 'INVALID_INPUT' }"
          data-testid="restart-holdings"
          :disabled="pending"
          @click="emit('restart')"
        >
          처음부터 다시 조회
        </button>
      </div>
    </div>
    <button
      v-if="canLoadMore"
      type="button"
      class="load-more"
      data-testid="load-more"
      :disabled="pending"
      :aria-busy="loadingNextPage"
      @click="emit('load-next')"
    >
      {{ loadingNextPage ? '불러오는 중…' : `더 보기 · ${holdingCount}종목 표시 중` }}
    </button>
    <p v-if="holdingCount > 0" id="holdings-quantity-note" class="note" data-testid="holdings-quantity-note">
      * 매매가능수량은 조회 시점 기준 참고값이며 실제 주문 가능 여부는 주문 결과로 확인됩니다.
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

.holding-title[href] {
  text-decoration: underline;
  text-underline-offset: 0.2em;
}

.holding-title[href]:hover,
.holding-title[href]:focus-visible {
  color: var(--accent);
  text-decoration-thickness: 2px;
}

.navigable {
  cursor: pointer;
}

.navigable:hover,
.navigable:hover .stock {
  background: var(--tint);
}

.holding-code {
  display: block;
  font-size: 0.8rem;
  font-weight: 400;
  color: var(--muted);
}

.batch th {
  padding-top: 1rem;
  font-size: 0.85rem;
  font-weight: 600;
  color: var(--muted);
  text-align: left;
}

.holding-partial {
  margin: 0.15rem 0 0;
  font-size: 0.8rem;
  font-weight: 400;
  color: var(--muted);
}

.mark {
  margin-left: 0.1rem;
  color: var(--muted);
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}

.note {
  margin: 0.5rem 0 0;
  font-size: 0.875rem;
  color: var(--muted);
}

.load-more {
  width: 100%;
  margin-top: 0.5rem;
}

.next-failed .actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem;
}

.primary {
  border-color: transparent;
  background: var(--accent);
  color: white;
}

.primary:hover:not(:disabled) {
  background: #4026a4;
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

  .batch-label {
    position: sticky;
    left: 0.5rem;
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
  tbody {
    display: block;
  }

  tr.batch,
  tr.batch th {
    display: block;
    padding: 0.5rem 0 0.25rem;
    border: 0;
  }

  tr[data-testid='holding-row'] {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 0.3rem 1rem;
    margin-bottom: 0.75rem;
    padding: 0.625rem 0.75rem;
    border: 1px solid var(--line);
    border-radius: 0.5rem;
  }

  th.stock {
    display: flex;
    flex-wrap: wrap;
    grid-column: 1 / -1;
    align-items: baseline;
    gap: 0 0.5rem;
    padding: 0 0 0.15rem;
    border: 0;
    white-space: normal;
  }

  .holding-title {
    max-width: 100%;
    font-size: 1.05rem;
    font-weight: 700;
    white-space: normal;
  }

  .holding-code {
    display: inline;
  }

  .holding-partial {
    flex-basis: 100%;
  }

  td {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    gap: 0.5rem;
    padding: 0;
    border: 0;
  }

  td::before {
    content: attr(data-label);
    font-size: 0.8rem;
    font-weight: 400;
    color: var(--muted);
  }

  td[data-label='매매가능수량']::before {
    content: attr(data-label) ' *';
  }

  td.profit {
    padding-bottom: 0.3rem;
    border-bottom: 1px solid var(--line);
    font-size: 1.125rem;
    font-weight: 700;
  }
}
</style>
