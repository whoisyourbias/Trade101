<script setup lang="ts">
import { computed } from 'vue'
import { profitTone } from '@/utils/profitTone'
import type { Portfolio, ScenarioStock } from '@/types/tutor'
import { actionLabels, formatPercent, formatShares, formatSignedWon, formatWon } from './tutorFormat'

const props = defineProps<{ portfolio: Portfolio; stocks: ScenarioStock[] }>()

const names = computed(() => new Map(props.stocks.map((stock) => [stock.symbol, stock.name])))
/** 공유 명세가 화면에 맡긴 두 차이만 계산한다. */
const availableCash = computed(() => props.portfolio.cash - props.portfolio.reservedCash)
</script>

<template>
  <section class="tutor-portfolio" aria-labelledby="tutor-portfolio-title">
    <h2 id="tutor-portfolio-title">내 가상 계좌</h2>
    <dl class="cash">
      <div><dt>현금</dt><dd data-test="cash">{{ formatWon(portfolio.cash) }}</dd></div>
      <div><dt>주문 대기 현금</dt><dd data-test="reserved-cash">{{ formatWon(portfolio.reservedCash) }}</dd></div>
      <div><dt>주문 가능액</dt><dd data-test="available-cash">{{ formatWon(availableCash) }}</dd></div>
    </dl>

    <div class="table-scroll" v-if="portfolio.holdings.length > 0">
      <table>
        <thead>
          <tr>
            <th scope="col" class="name">종목</th><th scope="col">보유</th><th scope="col">매도 대기</th><th scope="col">매도 가능</th>
            <th scope="col">평균단가</th><th scope="col">매입금액</th><th scope="col">평가금액</th>
            <th scope="col">평가손익</th><th scope="col">수익률</th><th scope="col">비중</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="holding in portfolio.holdings" :key="holding.symbol" :data-test="`holding-${holding.symbol}`">
            <th scope="row" class="name">{{ names.get(holding.symbol) ?? holding.symbol }}</th>
            <td>{{ formatShares(holding.quantity) }}</td>
            <td>{{ formatShares(holding.reservedQuantity) }}</td>
            <td data-test="available-quantity">{{ formatShares(holding.quantity - holding.reservedQuantity) }}</td>
            <td>{{ formatWon(holding.averagePrice) }}</td>
            <td>{{ formatWon(holding.purchaseAmount) }}</td>
            <td>{{ formatWon(holding.marketValue) }}</td>
            <td :class="profitTone(holding.unrealizedPnl)">{{ formatSignedWon(holding.unrealizedPnl) }}</td>
            <td :class="profitTone(holding.returnRate)">{{ formatPercent(holding.returnRate, true) }}</td>
            <td data-test="weight">{{ formatPercent(holding.weight) }}</td>
          </tr>
        </tbody>
      </table>
      <p class="note" data-test="weight-note">비중은 현금을 제외한 보유 주식 평가금액 기준입니다.</p>
    </div>
    <p v-else class="note">보유한 주식이 없습니다.</p>

    <ul class="pending" v-if="portfolio.pendingOrders.length > 0" aria-label="체결 대기 주문">
      <li v-for="(order, index) in portfolio.pendingOrders" :key="index">
        대기 · {{ names.get(order.symbol) ?? order.symbol }} {{ actionLabels[order.action] }}
        {{ formatWon(order.limitPrice) }} {{ formatShares(order.quantity) }}
      </li>
    </ul>

    <dl class="totals">
      <div><dt>총매입금액</dt><dd>{{ formatWon(portfolio.totalPurchaseAmount) }}</dd></div>
      <div><dt>총평가금액</dt><dd>{{ formatWon(portfolio.totalMarketValue) }}</dd></div>
      <div><dt>총평가손익</dt><dd :class="profitTone(portfolio.totalUnrealizedPnl)" data-test="total-unrealized">{{ formatSignedWon(portfolio.totalUnrealizedPnl) }}</dd></div>
      <div><dt>총수익률</dt><dd :class="profitTone(portfolio.totalReturnRate)">{{ formatPercent(portfolio.totalReturnRate, true) }}</dd></div>
      <div><dt>누적 실현손익</dt><dd :class="profitTone(portfolio.realizedPnl)" data-test="realized">{{ formatSignedWon(portfolio.realizedPnl) }}</dd></div>
      <div><dt>총자산</dt><dd>{{ formatWon(portfolio.totalAssets) }}</dd></div>
    </dl>
  </section>
</template>

<style scoped>
.tutor-portfolio { border: 1px solid var(--line); border-radius: 12px; padding: 1rem; background: #fff; }
h2 { margin: 0 0 0.75rem; font-size: 1.05rem; }
dl { display: grid; grid-template-columns: repeat(auto-fit, minmax(9rem, 1fr)); gap: 0.5rem; margin: 0; }
dl div { background: var(--tint); border-radius: 8px; padding: 0.5rem 0.75rem; }
dt { color: var(--muted); font-size: 0.8rem; }
dd { margin: 0.2rem 0 0; font-weight: 700; }
.totals { margin-top: 0.75rem; }
.table-scroll { overflow-x: auto; margin-top: 0.75rem; }
table { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
th, td { padding: 0.4rem 0.5rem; border-bottom: 1px solid var(--line); text-align: right; white-space: nowrap; }
.name { text-align: left; }
.note { color: var(--muted); font-size: 0.8rem; margin: 0.4rem 0 0; }
.pending { margin: 0.75rem 0 0; padding-left: 1.1rem; color: var(--muted); font-size: 0.9rem; }
</style>
