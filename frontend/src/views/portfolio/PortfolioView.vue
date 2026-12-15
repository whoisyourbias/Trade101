<script setup lang="ts">
import { computed, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { usePortfolio } from './usePortfolio'

const router = useRouter()
const auth = useAuthStore()
const { balance, latestBalance, accessError, retryBalance, refreshAll, refreshBlocked } = usePortfolio()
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
    { label: '총평가손익', value: format(summary.totalEvaluationProfitLoss, '원', signed) },
    { label: '총수익률', value: format(summary.totalProfitRatePercent, '%', signed) },
  ]
})

watch([() => auth.session, accessError], ([session, error]) => {
  if (!session.authenticated || error?.status === 401) {
    void router.replace({ name: 'login', query: { next: 'portfolio' } })
  } else if (session.kiwoomConnectionStatus !== 'CONNECTED' || error?.code === 'KIWOOM_CONNECTION_REQUIRED') {
    void router.replace({ name: 'kiwoom-connection' })
  }
})
</script>

<template>
  <main class="member-panel wide">
    <header class="portfolio-heading">
      <h1>포트폴리오</h1>
      <button type="button" data-testid="refresh-all" :disabled="refreshBlocked" @click="refreshAll">
        전체 새로고침
      </button>
    </header>

    <section aria-labelledby="portfolio-summary">
      <h2 id="portfolio-summary">계좌 요약</h2>
      <p v-if="balance.pending" role="status">잔고를 조회하는 중입니다.</p>
      <div v-if="balance.error">
        <p role="alert">{{ balance.error.message }}</p>
        <button type="button" data-testid="retry-balance" :disabled="balance.pending" @click="retryBalance">
          잔고 다시 시도
        </button>
      </div>
      <template v-if="latestBalance">
        <dl class="summary">
          <div v-for="item in summaryItems" :key="item.label">
            <dt>{{ item.label }}</dt>
            <dd>{{ item.value }}</dd>
          </div>
        </dl>
        <p>
          {{ balance.stale ? '이전 조회' : '잔고 조회 완료' }}
          <time :datetime="latestBalance.queriedAt">{{ dateTime.format(new Date(latestBalance.queriedAt)) }} KST</time>
        </p>
      </template>
    </section>
  </main>
</template>

<style scoped>
.portfolio-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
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
