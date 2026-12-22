<script setup lang="ts">
import { computed } from 'vue'
import type { AnswerTarget, Material, MaterialRow, Portfolio, ScenarioStock } from '@/types/tutor'
import AssetGraph from './AssetGraph.vue'
import CandleChart from './CandleChart.vue'
import MaterialTable from './MaterialTable.vue'
import { materialLayouts } from './materialColumns'

const props = defineProps<{
  material: Material
  /** 회원 가상 계좌 자료가 기준으로 삼는 단계 진입 잔고 */
  portfolio: Portfolio | null
  /** 종목 코드를 회원이 읽을 종목명으로 바꾸는 시나리오 종목 */
  stocks: ScenarioStock[]
  targets?: AnswerTarget[]
  selected?: string | null
  disabled?: boolean
}>()
const emit = defineEmits<{ select: [targetId: string] }>()

const isExample = computed(() => props.material.source === 'EXAMPLE')
const title = computed(() => materialLayouts[props.material.kind].title)

/** 회원 계좌 잔고 자료는 진입 잔고에서 종목 한 행을 만든다. 미보유 종목 수량은 0이다. */
const rows = computed<MaterialRow[]>(() => {
  if (props.material.source === 'EXAMPLE') return props.material.data.rows ?? []
  const symbol = props.material.data.symbol ?? ''
  const portfolio = props.portfolio
  if (portfolio === null) return []
  const holding = portfolio.holdings.find((candidate) => candidate.symbol === symbol)
  const quantity = holding?.quantity ?? 0
  const reservedQuantity = holding?.reservedQuantity ?? 0
  const stockName = props.stocks.find((stock) => stock.symbol === symbol)?.name ?? symbol
  return [{
    id: symbol, symbol: stockName, quantity, reservedQuantity, availableQuantity: quantity - reservedQuantity,
    cash: portfolio.cash, reservedCash: portfolio.reservedCash, availableCash: portfolio.cash - portfolio.reservedCash,
  }]
})
</script>

<template>
  <figure class="material" :class="isExample ? 'example' : 'account'" :data-kind="material.kind">
    <figcaption>
      <span class="badge" data-test="material-source">{{ isExample ? '예시 자료' : '내 가상 계좌' }}</span>
      <strong>{{ title }}</strong>
      <span v-if="isExample" class="hint">미리 만든 자료로, 내 가상 계좌와는 관계없습니다.</span>
    </figcaption>
    <CandleChart v-if="material.kind === 'CANDLE'" :rows="rows" />
    <AssetGraph v-if="material.kind === 'ASSET_GRAPH'" :rows="rows" />
    <MaterialTable
      :kind="material.kind"
      :rows="rows"
      :targets="targets"
      :selected="selected"
      :disabled="disabled"
      @select="emit('select', $event)"
    />
  </figure>
</template>

<style scoped>
.material { margin: 0; padding: 0.85rem; border-radius: 8px; background: #fff; }
.material.example { border: 1px dashed #b8b0e6; background: #fbfaff; }
.material.account { border: 1px solid var(--accent); }
figcaption { display: flex; flex-wrap: wrap; align-items: center; gap: 0.5rem; margin-bottom: 0.6rem; }
.badge { font-size: 0.75rem; font-weight: 700; padding: 0.15rem 0.5rem; border-radius: 6px; background: var(--tint); color: var(--accent); }
.account .badge { background: var(--accent); color: #fff; }
.hint { color: var(--muted); font-size: 0.8rem; }
</style>
