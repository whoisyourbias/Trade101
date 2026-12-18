<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import type { OrderHistorySide } from '@/types/order'
import OrderChangeDialog, { type OrderChangeKind, type OrderChangeTarget } from './OrderChangeDialog.vue'
import { useOrderHistory, type OrderHistoryTab, type UnfilledOrderRow } from './useOrderHistory'

const router = useRouter()
const auth = useAuthStore()
const history = useOrderHistory()
const {
  activeTab, draft, filterError, accessRecovery, unfilledRows, executionRows, canLoadMore,
  selectTab, applyFilter, retry, loadMore,
} = history
history.start()

const number = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 20 })
const tabs: { id: OrderHistoryTab; label: string }[] = [
  { id: 'unfilled', label: '미체결' },
  { id: 'executions', label: '체결' },
]
const sideLabels: Record<string, string> = { BUY: '매수', SELL: '매도', UNKNOWN: '알 수 없음' }

const visible = computed(() => activeTab.value === 'unfilled' ? history.unfilled : history.executions)
const visibleRowCount = computed(() =>
  activeTab.value === 'unfilled' ? unfilledRows.value.length : executionRows.value.length)
const emptyMessage = computed(() => activeTab.value === 'unfilled'
  ? '조건에 맞는 미체결 주문이 없습니다.' : '조건에 맞는 체결 내역이 없습니다.')
const firstPageFailed = computed(() => visible.value.status === 'error' && visible.value.failedRequest === 'first')
const morePageFailed = computed(() => visible.value.status === 'error' && visible.value.failedRequest === 'more')

function format(value: number | null, unit: string) {
  return value === null ? '—' : `${number.format(value)}${unit}`
}

function text(value: string | null) {
  return value === null || value === '' ? '—' : value
}

function sideLabel(side: OrderHistorySide) {
  return side === null ? '—' : sideLabels[side] ?? '—'
}

function sideTone(side: OrderHistorySide) {
  if (side === 'BUY') return 'gain'
  return side === 'SELL' ? 'loss' : undefined
}

type ChangeRequest = {
  kind: OrderChangeKind
  target: OrderChangeTarget
  remainingQuantity: number
  openedSequence: number
}
const change = shallowRef<ChangeRequest>()
const unknownResults = new Set<string>()

const changeRemainingQuantity = computed(() => {
  const request = change.value
  if (!request) return 0
  // 대화상자를 연 뒤 받은 이벤트만 입력 상한에 반영한다.
  const update = history.orders.latest(request.target.orderNumber, request.openedSequence)
  return update?.remainingQuantity ?? request.remainingQuantity
})

function changeTarget(row: UnfilledOrderRow): ChangeRequest['target'] | undefined {
  if (!row.orderNumber || !row.stockCode || row.remainingQuantity === null) return undefined
  if (row.remainingQuantity < 1 && !row.changeBlocked) return undefined
  return { orderNumber: row.orderNumber, stockCode: row.stockCode, stockName: row.stockName, orderPrice: row.orderPrice }
}

function canAmend(row: UnfilledOrderRow) {
  return row.orderTypeLabel === '보통' && changeTarget(row) !== undefined
}

function canCancel(row: UnfilledOrderRow) {
  return changeTarget(row) !== undefined
}

function openChange(kind: OrderChangeKind, row: UnfilledOrderRow) {
  const target = changeTarget(row)
  if (!target || row.changeBlocked || row.remainingQuantity === null) return
  change.value = { kind, target, remainingQuantity: row.remainingQuantity, openedSequence: history.orders.sequence }
}

function closeChange() {
  change.value = undefined
}

function noteUnknown(orderNumber: string) {
  unknownResults.add(orderNumber)
}

watch(() => auth.session, (session) => {
  if (!session.authenticated) void router.replace({ name: 'login', query: { next: 'trade' } })
  else if (session.kiwoomConnectionStatus !== 'CONNECTED') void router.replace({ name: 'kiwoom-connection' })
})
</script>

<template>
  <main class="member-panel wide trade">
    <h1>주문 내역</h1>

    <form class="filter" novalidate aria-label="주문 내역 필터" @submit.prevent="applyFilter">
      <label>
        종목코드
        <input v-model="draft.stockCode" data-testid="filter-stock-code" type="text" maxlength="6"
          autocomplete="off" placeholder="전체" :aria-invalid="Boolean(filterError)"
          :aria-describedby="filterError ? 'history-stock-code-error' : undefined" />
        <span v-if="filterError" id="history-stock-code-error" role="alert">{{ filterError }}</span>
      </label>
      <label>
        방향
        <select v-model="draft.side" data-testid="filter-side">
          <option value="ALL">전체</option>
          <option value="BUY">매수</option>
          <option value="SELL">매도</option>
        </select>
      </label>
      <button type="submit" class="primary">적용</button>
    </form>

    <div class="tabs" role="tablist" aria-label="주문 내역 종류">
      <button v-for="tab in tabs" :id="`history-tab-${tab.id}`" :key="tab.id" type="button" role="tab"
        :data-testid="`tab-${tab.id}`" :aria-selected="activeTab === tab.id" aria-controls="history-panel"
        @click="selectTab(tab.id)">
        {{ tab.label }}
      </button>
    </div>

    <section id="history-panel" role="tabpanel" :aria-labelledby="`history-tab-${activeTab}`"
      :aria-busy="visible.status === 'loading' || visible.status === 'refreshing'">
      <div v-if="accessRecovery" class="notice">
        <p role="status">주문 내역 조회가 중단되었습니다. 로그인과 계좌 연결 상태를 확인하고 있습니다.</p>
        <button type="button" data-testid="retry-history" @click="retry">다시 조회</button>
      </div>
      <template v-else>
        <p v-if="visible.status === 'loading'" role="status">주문 내역을 불러오는 중입니다.</p>
        <p v-else-if="visible.status === 'refreshing'" role="status">주문 내역을 다시 조회하는 중입니다.</p>
        <div v-if="firstPageFailed" class="notice">
          <p role="alert">{{ visible.error?.message }}</p>
          <button type="button" data-testid="retry-history" @click="retry">다시 조회</button>
        </div>
        <p v-if="visible.status === 'ready' && visibleRowCount === 0">{{ emptyMessage }}</p>

        <div v-if="visibleRowCount > 0" class="table-scroll">
          <table v-if="activeTab === 'unfilled'">
            <thead>
              <tr>
                <th scope="col" class="stock">종목</th>
                <th scope="col">방향</th>
                <th scope="col">상태</th>
                <th scope="col">주문가격</th>
                <th scope="col">주문수량</th>
                <th scope="col">체결</th>
                <th scope="col">잔량</th>
                <th scope="col">동작</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, index) in unfilledRows" :key="`${index}-${row.orderNumber}`">
                <td class="stock"><strong>{{ text(row.stockName) }}</strong> <span>{{ text(row.stockCode) }}</span></td>
                <td :class="sideTone(row.side)">{{ sideLabel(row.side) }}</td>
                <td>{{ text(row.orderStatusLabel) }}</td>
                <td>{{ format(row.orderPrice, '원') }}</td>
                <td>{{ format(row.orderQuantity, '주') }}</td>
                <td>{{ format(row.liveFilledQuantity, '주') }}</td>
                <td>{{ format(row.remainingQuantity, '주') }}</td>
                <td class="row-actions">
                  <button v-if="canAmend(row)" type="button" :disabled="row.changeBlocked"
                    @click="openChange('AMEND', row)">가격 정정</button>
                  <button v-if="canCancel(row)" type="button" :disabled="row.changeBlocked"
                    @click="openChange('CANCEL', row)">취소</button>
                </td>
              </tr>
            </tbody>
          </table>
          <table v-else>
            <thead>
              <tr>
                <th scope="col" class="stock">종목</th>
                <th scope="col">방향</th>
                <th scope="col">체결가격</th>
                <th scope="col">체결수량</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, index) in executionRows" :key="`${index}-${row.orderNumber}`">
                <td class="stock"><strong>{{ text(row.stockName) }}</strong> <span>{{ text(row.stockCode) }}</span></td>
                <td :class="sideTone(row.side)">{{ sideLabel(row.side) }}</td>
                <td>{{ format(row.filledPrice, '원') }}</td>
                <td>{{ format(row.filledQuantity, '주') }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <p v-if="morePageFailed" role="alert">{{ visible.error?.message }}</p>
        <p v-if="visible.status === 'loading-more'" role="status">다음 페이지를 불러오는 중입니다.</p>
        <button v-if="canLoadMore" type="button" data-testid="load-more" @click="loadMore">더 보기</button>
      </template>
    </section>

    <OrderChangeDialog v-if="change" :key="`${change.kind}-${change.target.orderNumber}`" :kind="change.kind"
      :target="change.target" :remaining-quantity="changeRemainingQuantity"
      :previous-result-unknown="unknownResults.has(change.target.orderNumber)"
      @close="closeChange" @changed="history.refreshUnfilled" @unknown="noteUnknown" />
  </main>
</template>

<style scoped>
.member-panel.wide.trade {
  width: min(100%, 1080px);
}

/* 오류 문구가 생겨도 입력칸과 적용 버튼이 같은 줄에 머물도록 이름·입력칸·오류를 subgrid 행으로 맞춘다. */
.filter {
  display: grid;
  grid-template-columns: 9rem repeat(2, max-content);
  grid-template-rows: auto auto auto;
  column-gap: 0.75rem;
  row-gap: 0.35rem;
  align-items: start;
  margin: 1rem 0;
}

.filter label {
  display: grid;
  grid-row: 1 / span 3;
  grid-template-rows: subgrid;
  font-size: 0.85rem;
  font-weight: 600;
}

.filter input,
.filter select {
  height: 2.75rem;
  margin: 0;
  padding: 0 0.75rem;
  border: 1px solid #d6d9e6;
  border-radius: 8px;
  background-color: white;
  color: inherit;
  font: inherit;
  font-size: 1rem;
  font-weight: 400;
}

.filter input {
  width: 9rem;
  text-transform: uppercase;
}

.filter select {
  appearance: none;
  min-width: 7rem;
  padding-right: 2.25rem;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='12' height='8' viewBox='0 0 12 8'%3E%3Cpath d='M1 1.5 6 6.5l5-5' fill='none' stroke='%2362687e' stroke-width='1.6' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E");
  background-repeat: no-repeat;
  background-position: right 0.85rem center;
  cursor: pointer;
}

.filter input:focus-visible,
.filter select:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 1px;
}

.filter button[type=submit] {
  grid-row: 2;
  height: 2.75rem;
  margin: 0;
  padding: 0 1.25rem;
}

.filter input[aria-invalid=true] {
  border-color: var(--rise);
}

.filter [role=alert] {
  color: var(--rise);
  font-weight: 400;
}

.primary {
  background: var(--accent);
  border-color: var(--accent);
  color: white;
}

.tabs {
  display: flex;
  gap: 0.25rem;
  border-bottom: 1px solid var(--line);
}

.tabs button {
  border: 0;
  border-bottom: 2px solid transparent;
  border-radius: 0;
  background: none;
  padding: 0.6rem 1rem;
  font-weight: 600;
}

.tabs button[aria-selected=true] {
  border-bottom-color: var(--accent);
  color: var(--accent);
}

.notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.75rem;
}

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

.stock {
  text-align: left;
}

.row-actions {
  display: flex;
  justify-content: flex-end;
  gap: 0.35rem;
}

.row-actions button {
  padding: 0.3rem 0.6rem;
  font-size: 0.85rem;
}

.stock span {
  color: var(--muted);
  font-size: 0.8rem;
  margin-left: 0.3rem;
}
</style>
