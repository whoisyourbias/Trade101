<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { ActionType, OrderAction, OrderType, ScenarioStock } from '@/types/tutor'
import { actionLabels, formatWon, orderTypeLabels } from './tutorFormat'

const props = defineProps<{
  stepId: string
  allowedActions: ActionType[]
  stocks: ScenarioStock[]
  tick: number
  disabled?: boolean
}>()
const emit = defineEmits<{ submit: [action: OrderAction] }>()

const action = ref<ActionType>('BUY')
const symbol = ref('')
const orderType = ref<OrderType>('MARKET')
const quantity = ref<string | number>('')
const limitPrice = ref<string | number>('')

function reset() {
  action.value = props.allowedActions[0] ?? 'HOLD'
  symbol.value = props.stocks[0]?.symbol ?? ''
  orderType.value = 'MARKET'
  quantity.value = ''
  limitPrice.value = ''
}
watch(() => props.stepId, reset, { immediate: true })

const isOrder = computed(() => action.value !== 'HOLD')

const order = computed<OrderAction | null>(() => {
  if (action.value === 'HOLD') return { stepId: props.stepId, action: 'HOLD' }
  const shares = Number(quantity.value)
  if (symbol.value === '' || !Number.isInteger(shares) || shares <= 0) return null
  if (orderType.value === 'MARKET') {
    return { stepId: props.stepId, action: action.value, symbol: symbol.value, orderType: 'MARKET', quantity: shares }
  }
  const price = Number(limitPrice.value)
  if (!Number.isInteger(price) || price <= 0) return null
  return { stepId: props.stepId, action: action.value, symbol: symbol.value, orderType: 'LIMIT', quantity: shares, limitPrice: price }
})

function submit() {
  if (order.value !== null && !props.disabled) emit('submit', order.value)
}
</script>

<template>
  <form class="order-form" @submit.prevent="submit">
    <fieldset :disabled="disabled">
      <div class="segmented" role="radiogroup" aria-label="주문 구분">
        <label v-for="option in allowedActions" :key="option" :class="{ active: action === option }">
          <input v-model="action" type="radio" :value="option" :data-action="option" />{{ actionLabels[option] }}
        </label>
      </div>
      <template v-if="isOrder">
        <label>
          <span>종목</span>
          <select v-model="symbol" data-test="symbol">
            <option v-for="stock in stocks" :key="stock.symbol" :value="stock.symbol">
              {{ stock.name }} ({{ formatWon(stock.prices[tick] ?? 0) }})
            </option>
          </select>
        </label>
        <div class="segmented" role="radiogroup" aria-label="주문 방식">
          <label v-for="option in (['MARKET', 'LIMIT'] as const)" :key="option" :class="{ active: orderType === option }">
            <input v-model="orderType" type="radio" :value="option" :data-order-type="option" />{{ orderTypeLabels[option] }}
          </label>
        </div>
        <label v-if="orderType === 'LIMIT'">
          <span>주문 가격(원)</span>
          <input v-model="limitPrice" type="number" min="1" step="1" inputmode="numeric" data-test="limit-price" />
        </label>
        <label>
          <span>수량(주)</span>
          <input v-model="quantity" type="number" min="1" step="1" inputmode="numeric" data-test="quantity" />
        </label>
      </template>
    </fieldset>
    <button type="submit" class="primary" :disabled="disabled || order === null" data-test="submit-order">
      {{ isOrder ? '주문 제출' : '관망하기' }}
    </button>
  </form>
</template>

<style scoped>
.order-form { display: grid; gap: 0.6rem; margin-top: 0.75rem; }
fieldset { border: 0; padding: 0; margin: 0; display: grid; gap: 0.6rem; }
label { display: grid; gap: 0.25rem; font-size: 0.9rem; }
input[type='number'], select { padding: 0.45rem 0.6rem; border: 1px solid var(--line); border-radius: 8px; font: inherit; max-width: 16rem; }
.segmented { display: flex; gap: 0.4rem; }
.segmented label { display: inline-flex; align-items: center; padding: 0.4rem 0.8rem; border: 1px solid var(--line); border-radius: 999px; cursor: pointer; }
.segmented label.active { border-color: var(--accent); background: var(--tint); color: var(--accent); font-weight: 700; }
.segmented input { position: absolute; opacity: 0; pointer-events: none; }
.primary { justify-self: start; padding: 0.55rem 1.1rem; border: 0; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; cursor: pointer; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
.primary:disabled { opacity: 0.5; cursor: default; }
</style>
