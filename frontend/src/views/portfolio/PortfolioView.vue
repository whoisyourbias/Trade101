<script setup lang="ts">
import { computed, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { profitTone } from '@/utils/profitTone'
import PortfolioHoldings from './PortfolioHoldings.vue'
import { usePortfolio } from './usePortfolio'

const router = useRouter()
const auth = useAuthStore()
const {
  balance, deposit, latestBalance, loadingNextPage, loadNextPage, accessRecovery, retryBalance, retryDeposit, refreshAll, refreshBlocked,
  connectRealtime, needsRefresh, refreshInterrupted, notificationsInterrupted, sessionCheck, recheckSession,
  canReconnect, reconnect,
} = usePortfolio()
connectRealtime()
const amount = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 20 })
const signed = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 20, signDisplay: 'exceptZero' })
const dateTime = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Seoul', dateStyle: 'short', timeStyle: 'short',
})

function format(value: number | null, unit: string, formatter = amount) {
  return value === null ? '확인 불가' : `${formatter.format(value)}${unit}`
}

const summaryItems = computed(() => {
  const summary = latestBalance.value?.summary
  if (!summary) return []
  return [
    { label: '총매입금액', value: format(summary.totalPurchaseAmount, '원') },
    { label: '총평가금액', value: format(summary.totalEvaluationAmount, '원') },
    {
      label: '총평가손익',
      value: format(summary.totalEvaluationProfitLoss, '원', signed),
      tone: profitTone(summary.totalEvaluationProfitLoss),
    },
    {
      label: '총수익률',
      value: format(summary.totalProfitRatePercent, '%', signed),
      tone: profitTone(summary.totalProfitRatePercent),
    },
  ]
})

const cashItems = computed(() => {
  const result = deposit.result
  if (!result) return []
  return [
    { label: '예수금', value: format(result.depositAmount, '원') },
    { label: '주문가능금액', value: format(result.availableOrderAmount, '원') },
    { label: 'D+1 추정예수금', value: format(result.estimatedDepositD1, '원') },
    { label: 'D+2 추정예수금', value: format(result.estimatedDepositD2, '원') },
  ]
})

function redirectToLogin() {
  return router.replace({ name: 'login', query: { next: 'portfolio' } })
}

watch(() => auth.session, (session) => {
  if (!session.authenticated) void redirectToLogin()
  else if (session.kiwoomConnectionStatus !== 'CONNECTED') {
    void router.replace({ name: 'kiwoom-connection' })
  }
})
</script>

<template>
  <main class="member-panel wide portfolio">
    <header class="portfolio-heading">
      <h1>포트폴리오</h1>
      <button v-if="sessionCheck === 'ready'" type="button" data-testid="refresh-all" :disabled="refreshBlocked" @click="refreshAll">
        전체 새로고침
      </button>
    </header>

    <p v-if="notificationsInterrupted" role="status">잔고 변경 알림이 중단되었습니다.</p>
    <button v-if="canReconnect && sessionCheck === 'ready'" type="button" @click="reconnect">
      알림 다시 연결
    </button>
    <p v-if="sessionCheck === 'checking'" role="status">로그인 상태 확인 중</p>
    <div v-else-if="sessionCheck === 'failed'">
      <p role="alert">로그인 상태를 확인하지 못했습니다.</p>
      <button type="button" data-testid="retry-session" @click="recheckSession">로그인 상태 다시 확인</button>
    </div>
    <template v-else>
      <section aria-labelledby="portfolio-summary">
        <h2 id="portfolio-summary">계좌 요약</h2>
        <p v-if="refreshInterrupted" role="status">전체 새로고침이 중단되었습니다.</p>
        <p v-if="accessRecovery" role="status">계좌 조회가 중단되었습니다. 전체 새로고침을 눌러 다시 조회해 주세요.</p>
        <p v-else-if="needsRefresh" role="status">
          잔고를 다시 조회해 주세요.
          <template v-if="latestBalance?.hasMore">더 보기로 이어 받은 종목은 변경 전후 잔고가 섞일 수 있습니다.</template>
        </p>
        <p v-if="balance.pending" role="status">잔고를 조회하는 중입니다.</p>
        <div v-if="balance.error && !balance.nextPageFailed">
          <p role="alert">{{ balance.error.message }}</p>
          <button type="button" data-testid="retry-balance" :disabled="balance.pending" @click="retryBalance">
            잔고 다시 시도
          </button>
        </div>
        <template v-if="latestBalance">
          <dl class="summary">
            <div v-for="item in summaryItems" :key="item.label">
              <dt>{{ item.label }}</dt>
              <dd :class="item.tone">{{ item.value }}</dd>
            </div>
          </dl>
          <p>
            {{ balance.stale ? '이전 조회' : '잔고 조회 완료' }}
            <time :datetime="latestBalance.queriedAt">{{ dateTime.format(new Date(latestBalance.queriedAt)) }} KST</time>
          </p>
        </template>
      </section>
      <section aria-labelledby="portfolio-cash">
        <h2 id="portfolio-cash">예수금</h2>
        <p v-if="deposit.pending" role="status">예수금을 조회하는 중입니다.</p>
        <div v-if="deposit.error">
          <p role="alert">{{ deposit.error.message }}</p>
          <button type="button" data-testid="retry-deposit" :disabled="deposit.pending" @click="retryDeposit">
            예수금 다시 시도
          </button>
        </div>
        <template v-if="deposit.result">
          <dl class="summary">
            <div v-for="item in cashItems" :key="item.label">
              <dt>{{ item.label }}</dt>
              <dd>{{ item.value }}</dd>
            </div>
          </dl>
          <p>주문가능금액만으로는 특정 종목의 매수 가능 수량이나 주문 성공을 확정할 수 없습니다.</p>
          <p>
            {{ deposit.stale ? '이전 조회' : '예수금 조회 완료' }}
            <time :datetime="deposit.result.queriedAt">{{ dateTime.format(new Date(deposit.result.queriedAt)) }} KST</time>
          </p>
        </template>
      </section>
      <section aria-labelledby="portfolio-holdings">
        <div class="section-heading">
          <h2 id="portfolio-holdings">보유 종목</h2>
          <p v-if="balance.result?.[0]" data-testid="holdings-queried-at">
            <template v-if="balance.stale">이전 조회 · </template><time :datetime="balance.result[0].queriedAt">{{ dateTime.format(new Date(balance.result[0].queriedAt)) }}</time> KST 조회
          </p>
        </div>
        <PortfolioHoldings
          :pages="balance.result ?? []"
          :pending="balance.pending"
          :loading-next-page="loadingNextPage"
          :stale="balance.stale"
          :next-page-error="balance.nextPageFailed ? balance.error : null"
          :load-failed="!!balance.error && !balance.nextPageFailed"
          @load-next="loadNextPage"
          @restart="retryBalance"
        />
      </section>
    </template>
  </main>
</template>

<style scoped>
.member-panel.wide.portfolio {
  width: min(100%, 1080px);
}

.portfolio-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
}

.section-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 0.25rem 0.75rem;
}

.section-heading p {
  margin: 0;
  font-size: 0.875rem;
  color: var(--muted);
}

.summary {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 9rem), 1fr));
  gap: 0.75rem;
  margin: 1rem 0;
}

.summary > div {
  padding: 0.75rem;
  border: 1px solid currentColor;
  border-radius: 0.5rem;
}

.summary dd {
  font-size: 1.125rem;
  font-weight: 700;
  margin: 0.35rem 0 0;
  overflow-wrap: anywhere;
}
</style>
