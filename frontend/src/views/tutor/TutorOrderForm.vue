<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { ActionType, OrderAction, OrderType, ScenarioStock } from '@/types/tutor'
import { actionLabels, formatShares, formatWon, orderTypeLabels } from './tutorFormat'

/** 실제 매수/매도 화면(StockOrderPanel)과 같은 순서와 이름으로 가상 주문을 받는다. */
const props = defineProps<{
  stepId: string
  allowedActions: ActionType[]
  stocks: ScenarioStock[]
  tick: number
  disabled?: boolean
}>()
const emit = defineEmits<{ submit: [action: OrderAction] }>()

type OrderSide = Exclude<ActionType, 'HOLD'>

const side = ref<OrderSide | null>(null)
const symbol = ref('')
const orderType = ref<OrderType>('LIMIT')
const quantity = ref('')
const price = ref('')
const quantityError = ref('')
const priceError = ref('')
const confirmed = ref<OrderAction | null>(null)

function reset() {
  side.value = null
  symbol.value = props.stocks[0]?.symbol ?? ''
  orderType.value = 'LIMIT'
  quantity.value = ''
  price.value = ''
  quantityError.value = ''
  priceError.value = ''
  confirmed.value = null
}
watch(() => props.stepId, reset, { immediate: true })

const sides = computed(() => (['BUY', 'SELL'] as const).filter((option) => props.allowedActions.includes(option)))
const canHold = computed(() => props.allowedActions.includes('HOLD'))
const stockName = computed(() => props.stocks.find((stock) => stock.symbol === symbol.value)?.name ?? symbol.value)

const validationMessage = '1~999999999999 사이의 정수를 입력해 주세요.'

function validAmount(value: string) {
  return /^[0-9]+$/.test(value) && Number(value) >= 1 && Number(value) <= 999999999999
}

function selectSide(next: OrderSide) {
  side.value = next
  confirmed.value = null
}

function selectType(next: OrderType) {
  orderType.value = next
  if (next === 'MARKET') {
    price.value = ''
    priceError.value = ''
  }
}

function confirm() {
  if (props.disabled || side.value === null) return
  quantityError.value = validAmount(quantity.value) ? '' : validationMessage
  priceError.value = orderType.value === 'LIMIT' && !validAmount(price.value) ? validationMessage : ''
  if (quantityError.value || priceError.value) return
  const base = { stepId: props.stepId, action: side.value, symbol: symbol.value, quantity: Number(quantity.value) }
  confirmed.value = orderType.value === 'LIMIT'
    ? { ...base, orderType: 'LIMIT', limitPrice: Number(price.value) }
    : { ...base, orderType: 'MARKET' }
}

function submit() {
  if (props.disabled || confirmed.value === null) return
  emit('submit', confirmed.value)
  // 거절이나 오답이면 입력한 값을 고쳐 다시 낼 수 있게 입력 화면으로 돌아간다.
  confirmed.value = null
}

function hold() {
  if (!props.disabled) emit('submit', { stepId: props.stepId, action: 'HOLD' })
}
</script>

<template>
  <section class="tutor-order" aria-label="주문 패널" :aria-busy="disabled">
    <div v-if="sides.length > 0" class="order-buttons" role="group" aria-label="주문 방향">
      <button
        v-for="option in sides"
        :key="option"
        type="button"
        :class="[option === 'BUY' ? 'buy' : 'sell', { other: side !== null && side !== option }]"
        :aria-pressed="side === option"
        :disabled="disabled"
        :data-action="option"
        @click="selectSide(option)"
      >{{ actionLabels[option] }}</button>
    </div>

    <template v-if="side !== null">
      <div class="panel-heading">
        <h3 :class="side === 'BUY' ? 'gain' : 'loss'">{{ actionLabels[side] }} 주문</h3>
        <strong v-if="stocks.length === 1">{{ stockName }}</strong>
      </div>

      <form v-if="confirmed === null" novalidate @submit.prevent="confirm">
        <label v-if="stocks.length > 1">
          종목
          <select v-model="symbol" :disabled="disabled" data-test="symbol">
            <option v-for="stock in stocks" :key="stock.symbol" :value="stock.symbol">
              {{ stock.name }} ({{ formatWon(stock.prices[tick] ?? 0) }})
            </option>
          </select>
        </label>
        <fieldset :disabled="disabled">
          <legend>주문 유형</legend>
          <div class="order-types">
            <button
              v-for="option in (['LIMIT', 'MARKET'] as const)"
              :key="option"
              type="button"
              :aria-pressed="orderType === option"
              :data-order-type="option"
              @click="selectType(option)"
            >{{ orderTypeLabels[option] }}</button>
          </div>
        </fieldset>
        <label>
          수량 (주)
          <input
            v-model="quantity"
            type="text"
            inputmode="numeric"
            autocomplete="off"
            required
            :disabled="disabled"
            :aria-invalid="Boolean(quantityError)"
            :aria-describedby="quantityError ? 'tutor-quantity-error' : undefined"
            data-test="quantity"
            @input="quantityError = ''"
          />
          <span v-if="quantityError" id="tutor-quantity-error" role="alert">{{ quantityError }}</span>
        </label>
        <label v-if="orderType === 'LIMIT'">
          가격 (원)
          <input
            v-model="price"
            type="text"
            inputmode="numeric"
            autocomplete="off"
            required
            :disabled="disabled"
            :aria-invalid="Boolean(priceError)"
            :aria-describedby="priceError ? 'tutor-price-error' : undefined"
            data-test="limit-price"
            @input="priceError = ''"
          />
          <span v-if="priceError" id="tutor-price-error" role="alert">{{ priceError }}</span>
        </label>
        <div class="actions">
          <button type="button" :disabled="disabled" data-test="close-order" @click="side = null">닫기</button>
          <button type="submit" class="primary" :disabled="disabled" data-test="confirm-order">주문 확인</button>
        </div>
      </form>

      <template v-else>
        <dl class="confirmation" data-test="confirmation">
          <div><dt>종목</dt><dd>{{ stockName }}</dd></div>
          <div><dt>주문 방향</dt><dd>{{ actionLabels[side] }}</dd></div>
          <div><dt>주문 유형</dt><dd>{{ orderTypeLabels[orderType] }}</dd></div>
          <div><dt>수량</dt><dd>{{ formatShares(confirmed.quantity ?? 0) }}</dd></div>
          <div v-if="confirmed.limitPrice !== undefined"><dt>가격</dt><dd>{{ formatWon(confirmed.limitPrice) }}</dd></div>
        </dl>
        <div class="actions">
          <button type="button" data-test="edit-order" @click="confirmed = null">수정</button>
          <button type="button" class="primary" :disabled="disabled" data-test="submit-order" @click="submit">최종 제출</button>
        </div>
      </template>
    </template>

    <!-- 튜토리얼 안내문이 '관망'이라고 부르므로 버튼에도 같은 말을 쓴다. -->
    <button v-if="canHold" type="button" class="hold" :disabled="disabled" data-action="HOLD" @click="hold">관망 (이번에는 주문하지 않기)</button>
  </section>
</template>

<style scoped>
.tutor-order, form { display: grid; gap: 0.9rem; }
.order-buttons, .actions { display: flex; gap: 0.5rem; }
.order-buttons button { flex: 1; padding-block: 0.65rem; color: white; }
.order-buttons .buy { background: var(--rise); border-color: var(--rise); }
.order-buttons .sell { background: var(--fall); border-color: var(--fall); }
.order-buttons button:hover:not(:disabled) { color: white; filter: brightness(0.9); }
.order-buttons .other { background: white; border-color: #d6d9e6; }
.order-buttons .buy.other, .order-buttons .buy.other:hover:not(:disabled) { color: var(--rise); }
.order-buttons .sell.other, .order-buttons .sell.other:hover:not(:disabled) { color: var(--fall); }
.panel-heading { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 0.5rem; }
h3 { margin: 0; font-size: 1.15rem; }
fieldset { border: 0; padding: 0; margin: 0; min-width: 0; }
legend { font-size: 0.85rem; font-weight: 600; margin-bottom: 0.4rem; }
.order-types { display: flex; gap: 0.5rem; }
.order-types button { flex: 1; }
.order-types button[aria-pressed='true'] { background: var(--tint); border-color: var(--accent); color: var(--accent); }
label { display: grid; gap: 0.4rem; font-size: 0.85rem; font-weight: 600; }
input, select { width: 100%; padding: 0.65rem; font: inherit; font-size: 1rem; font-weight: 400; }
input { text-align: right; }
select { border: 1px solid #d6d9e6; border-radius: 8px; background: white; color: inherit; }
input[aria-invalid='true'] { border-color: var(--rise); }
.actions .primary { flex: 1; background: var(--accent); border-color: var(--accent); color: white; }
.actions .primary:hover:not(:disabled) { background: #4028a5; color: white; }
.confirmation { margin: 0; }
.confirmation div { display: flex; justify-content: space-between; gap: 1rem; padding: 0.6rem 0; border-bottom: 1px solid var(--line); }
dt { color: var(--muted); font-size: 0.9rem; }
dd { margin: 0; font-weight: 600; }
.hold { color: var(--muted); }
</style>
