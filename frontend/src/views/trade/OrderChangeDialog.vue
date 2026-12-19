<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { ApiError } from '@/api/errors'
import { amendOrder, cancelOrder, unknownOrderMessage } from '@/api/order'

export type OrderChangeKind = 'AMEND' | 'CANCEL'
export type OrderChangeTarget = {
  orderNumber: string
  stockCode: string
  stockName: string | null
  orderPrice: number | null
}

const props = defineProps<{
  kind: OrderChangeKind
  target: OrderChangeTarget
  remainingQuantity: number
  previousResultUnknown?: boolean
}>()
const emit = defineEmits<{ close: []; changed: []; unknown: [orderNumber: string] }>()

type Stage = 'EDIT' | 'CONFIRM' | 'SUBMITTING' | 'ACCEPTED' | 'REJECTED' | 'PROCESSING' | 'UNKNOWN' | 'ERROR'
type Draft = { scope: 'ALL' | 'PARTIAL'; quantity: number; price?: number }

const stage = ref<Stage>('EDIT')
const scope = ref<'ALL' | 'PARTIAL'>('ALL')
const quantity = ref('')
const price = ref(props.kind === 'AMEND' && props.target.orderPrice !== null ? String(props.target.orderPrice) : '')
const quantityError = ref('')
const priceError = ref('')
const confirmed = ref<Draft>()
const newOrderNumber = ref('')
const message = ref('')
const errorAction = ref<'retry' | 'edit' | 'login' | 'connection'>()
let idempotencyKey: string | undefined
let disposed = false

onUnmounted(() => { disposed = true })

const number = new Intl.NumberFormat('ko-KR')
const actionLabel = computed(() => props.kind === 'AMEND' ? '정정' : '취소')
const title = computed(() => props.kind === 'AMEND' ? '가격 정정' : '주문 취소')
const nothingToChange = computed(() => props.remainingQuantity < 1)
const confirmedExceedsRemaining = computed(() =>
  confirmed.value?.scope === 'PARTIAL' && confirmed.value.quantity > props.remainingQuantity)
const submitBlocked = computed(() => nothingToChange.value || confirmedExceedsRemaining.value)
const priceMessage = '1~999999999999 사이의 정수를 입력해 주세요.'

watch(() => props.remainingQuantity, (remaining) => {
  if (stage.value === 'EDIT' && scope.value === 'PARTIAL' && remaining >= 1
    && quantity.value !== '' && !validQuantity(quantity.value)) {
    quantityError.value = quantityMessage()
  }
})

function validAmount(value: string) {
  return value.length > 0 && !/[^0-9]/.test(value) && Number(value) >= 1 && Number(value) <= 999999999999
}

function quantityMessage() {
  return `1~${number.format(props.remainingQuantity)} 사이의 정수를 입력해 주세요.`
}

function validQuantity(value: string) {
  return validAmount(value) && Number(value) <= props.remainingQuantity
}

function sameDraft(previous: Draft, next: Draft) {
  return previous.scope === next.scope && previous.quantity === next.quantity && previous.price === next.price
}

function confirm() {
  if (stage.value !== 'EDIT' || nothingToChange.value) return
  quantityError.value = scope.value === 'PARTIAL' && !validQuantity(quantity.value) ? quantityMessage() : ''
  priceError.value = props.kind === 'AMEND' && !validAmount(price.value) ? priceMessage : ''
  if (quantityError.value || priceError.value) return

  const draft: Draft = {
    scope: scope.value,
    quantity: scope.value === 'ALL' ? 0 : Number(quantity.value),
    ...(props.kind === 'AMEND' ? { price: Number(price.value) } : {}),
  }
  if (confirmed.value && !sameDraft(confirmed.value, draft)) idempotencyKey = undefined
  confirmed.value = draft
  stage.value = 'CONFIRM'
}

function edit() {
  if (stage.value !== 'CONFIRM' && stage.value !== 'REJECTED'
    && !(stage.value === 'ERROR' && errorAction.value === 'edit')) return
  if (stage.value !== 'CONFIRM') {
    idempotencyKey = undefined
    confirmed.value = undefined
  }
  stage.value = 'EDIT'
}

function close() {
  if (stage.value !== 'SUBMITTING') emit('close')
}

function handleFailure(error: unknown, sent: boolean) {
  const code = error instanceof ApiError ? error.code : undefined
  const status = error instanceof ApiError ? error.status : undefined
  message.value = error instanceof ApiError && typeof error.message === 'string' && error.message
    ? error.message : `${actionLabel.value} 요청을 처리하지 못했습니다.`
  errorAction.value = undefined
  stage.value = 'ERROR'

  if (code === 'AUTH_REQUIRED' && status === 401) {
    errorAction.value = 'login'
  } else if (((code === 'KIWOOM_CONNECTION_REQUIRED' || code === 'KIWOOM_IP_UNREGISTERED') && status === 403)
    || (code === 'KIWOOM_CREDENTIAL_INVALID' && status === 400)) {
    errorAction.value = 'connection'
  } else if (!sent) {
    message.value = `${actionLabel.value} 요청을 전송하지 못했습니다. 다시 제출해 주세요.`
    errorAction.value = 'retry'
  } else if ((code === 'CSRF_INVALID' && status === 403) || (code === 'KIWOOM_RATE_LIMIT' && status === 429)
    || (code === 'KIWOOM_UPSTREAM_ERROR' && status === 502)) {
    errorAction.value = 'retry'
  } else if (code === 'INVALID_INPUT' && status === 400) {
    errorAction.value = 'edit'
  } else if (status === 422) {
    stage.value = 'REJECTED'
    emit('changed')
  } else if (code === 'ORDER_PROCESSING' && status === 409) {
    stage.value = 'PROCESSING'
    message.value = '주문을 처리 중입니다. 주문 내역을 확인해 주세요.'
  } else if (code === 'IDEMPOTENCY_KEY_CONFLICT' && status === 409) {
    message.value = '같은 요청 키에 다른 주문 내용이 사용되었습니다.'
  } else {
    stage.value = 'UNKNOWN'
    message.value = unknownOrderMessage
    emit('unknown', props.target.orderNumber)
  }
}

async function submit() {
  const draft = confirmed.value
  if (stage.value !== 'CONFIRM' || !draft || submitBlocked.value) return
  stage.value = 'SUBMITTING'
  let sent = false
  const onSend = () => { sent = true }
  const base = { stockCode: props.target.stockCode, quantity: draft.quantity }
  try {
    idempotencyKey ??= crypto.randomUUID()
    const result = props.kind === 'AMEND'
      ? await amendOrder(props.target.orderNumber, { ...base, price: draft.price! }, idempotencyKey, onSend)
      : await cancelOrder(props.target.orderNumber, base, idempotencyKey, onSend)
    if (disposed) return
    newOrderNumber.value = result.orderNumber
    stage.value = 'ACCEPTED'
    emit('changed')
  } catch (error) {
    if (!disposed) handleFailure(error, sent)
  }
}

function retry() {
  if (stage.value === 'ERROR' && errorAction.value === 'retry') stage.value = 'CONFIRM'
}
</script>

<template>
  <div class="backdrop">
    <section class="order-change surface" role="dialog" aria-modal="true" aria-labelledby="order-change-title"
      :aria-busy="stage === 'SUBMITTING'">
      <div class="heading">
        <h2 id="order-change-title">{{ title }}</h2>
        <p>{{ target.stockName ?? '—' }} <span>{{ target.stockCode }} · 주문번호 {{ target.orderNumber }}</span></p>
      </div>

      <p v-if="previousResultUnknown && stage === 'EDIT'" role="status" data-testid="previous-unknown">
        이 주문의 이전 정정·취소 결과를 확인하지 못했습니다. 주문 내역을 먼저 확인해 주세요.
      </p>
      <p v-if="nothingToChange && (stage === 'EDIT' || stage === 'CONFIRM')" role="alert" data-testid="nothing-to-change">
        정정·취소할 수량이 없습니다. 주문 내역을 확인해 주세요.
      </p>

      <form v-if="stage === 'EDIT'" novalidate @submit.prevent="confirm">
        <p class="remaining">현재 잔량 {{ number.format(remainingQuantity) }}주</p>
        <label v-if="kind === 'AMEND'">
          새 가격 (원)
          <input v-model="price" data-testid="change-price" type="text" inputmode="numeric" autocomplete="off" required
            :aria-invalid="Boolean(priceError)" :aria-describedby="priceError ? 'change-price-error' : undefined"
            @input="priceError = ''" />
          <span v-if="priceError" id="change-price-error" role="alert">{{ priceError }}</span>
        </label>
        <fieldset>
          <legend>{{ actionLabel }} 수량</legend>
          <label class="choice">
            <input v-model="scope" type="radio" value="ALL" data-testid="scope-all" @change="quantityError = ''" />
            잔량 전부
          </label>
          <label class="choice">
            <input v-model="scope" type="radio" value="PARTIAL" data-testid="scope-partial" />
            일부
          </label>
        </fieldset>
        <label v-if="scope === 'PARTIAL'">
          수량 (주)
          <input v-model="quantity" data-testid="change-quantity" type="text" inputmode="numeric" autocomplete="off" required
            :aria-invalid="Boolean(quantityError)" :aria-describedby="quantityError ? 'change-quantity-error' : undefined"
            @input="quantityError = ''" />
          <span v-if="quantityError" id="change-quantity-error" role="alert">{{ quantityError }}</span>
        </label>
        <div class="actions">
          <button type="button" @click="close">닫기</button>
          <button type="submit" class="primary" :disabled="nothingToChange">{{ actionLabel }} 확인</button>
        </div>
      </form>

      <template v-else-if="(stage === 'CONFIRM' || stage === 'SUBMITTING') && confirmed">
        <dl class="confirmation">
          <div><dt>대상 주문번호</dt><dd>{{ target.orderNumber }}</dd></div>
          <div><dt>종목</dt><dd>{{ target.stockName ?? '—' }} ({{ target.stockCode }})</dd></div>
          <div>
            <dt>{{ actionLabel }} 수량</dt>
            <dd>{{ confirmed.scope === 'ALL' ? '잔량 전부' : `${number.format(confirmed.quantity)}주` }}</dd>
          </div>
          <div v-if="confirmed.price !== undefined"><dt>새 가격</dt><dd>{{ number.format(confirmed.price) }}원</dd></div>
        </dl>
        <p v-if="stage === 'CONFIRM' && confirmedExceedsRemaining && !nothingToChange" role="alert"
          data-testid="quantity-exceeds-remaining">
          남은 수량이 {{ number.format(remainingQuantity) }}주로 줄었습니다. 수량을 다시 입력해 주세요.
        </p>
        <p v-if="stage === 'SUBMITTING'" role="status">{{ actionLabel }} 요청 응답을 기다리는 중입니다.</p>
        <div class="actions">
          <button type="button" :disabled="stage === 'SUBMITTING'" @click="close">닫기</button>
          <button type="button" :disabled="stage === 'SUBMITTING'" @click="edit">수정</button>
          <button type="button" class="primary" data-testid="submit-change"
            :disabled="stage === 'SUBMITTING' || submitBlocked" @click="submit">최종 제출</button>
        </div>
      </template>

      <template v-else>
        <div v-if="stage === 'ACCEPTED'" role="status" class="result">
          <strong>{{ actionLabel }} 요청 접수</strong>
          <p>{{ actionLabel }} 요청이 접수되었습니다. 새 주문번호 <strong>{{ newOrderNumber }}</strong></p>
          <p>체결·취소 결과는 주문 내역에서 확인해 주세요.</p>
        </div>
        <div v-else class="result" :role="stage === 'PROCESSING' ? 'status' : 'alert'">
          <strong v-if="stage === 'REJECTED'">{{ actionLabel }} 거절</strong>
          <strong v-else-if="stage === 'PROCESSING'">처리 중</strong>
          <strong v-else-if="stage === 'UNKNOWN'">결과 미확인</strong>
          <strong v-else>{{ actionLabel }} 오류</strong>
          <p>{{ message }}</p>
        </div>
        <div class="actions">
          <button type="button" @click="close">닫기</button>
          <button v-if="stage === 'REJECTED'" type="button" @click="edit">다시 입력</button>
          <button v-if="stage === 'ERROR' && errorAction === 'edit'" type="button" @click="edit">조건 수정</button>
          <button v-if="stage === 'ERROR' && errorAction === 'retry'" type="button" class="primary" @click="retry">다시 제출</button>
          <RouterLink v-if="stage === 'ERROR' && errorAction === 'login'" :to="{ name: 'login', query: { next: 'trade' } }">로그인</RouterLink>
          <RouterLink v-if="stage === 'ERROR' && errorAction === 'connection'" :to="{ name: 'kiwoom-connection' }">모의투자 연결 설정</RouterLink>
        </div>
      </template>
    </section>
  </div>
</template>

<style scoped>
.backdrop {
  position: fixed;
  inset: 0;
  display: grid;
  place-items: center;
  padding: 1rem;
  background: rgb(20 22 35 / 40%);
  z-index: 20;
}

.order-change {
  width: min(100%, 28rem);
  padding: clamp(1rem, 3vw, 1.5rem);
  display: grid;
  gap: 1rem;
  background: white;
}

h2 {
  margin: 0;
  font-size: 1.15rem;
}

.heading p span,
.remaining {
  color: var(--muted);
  font-size: 0.85rem;
}

form {
  display: grid;
  gap: 0.9rem;
}

fieldset {
  border: 0;
  padding: 0;
  margin: 0;
  display: flex;
  gap: 1rem;
}

legend {
  font-size: 0.85rem;
  font-weight: 600;
  margin-bottom: 0.4rem;
}

label {
  display: grid;
  gap: 0.4rem;
  font-size: 0.85rem;
  font-weight: 600;
}

label.choice {
  display: flex;
  align-items: center;
  gap: 0.35rem;
  font-weight: 400;
}

input[type=text] {
  width: 100%;
  padding: 0.65rem;
  font-size: 1rem;
  font-weight: 400;
}

input[aria-invalid=true] {
  border-color: var(--rise);
}

[role=alert] {
  color: var(--rise);
}

.actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 0.5rem;
}

.actions a {
  color: var(--accent);
  font-weight: 600;
  font-size: 0.9rem;
}

.primary {
  background: var(--accent);
  border-color: var(--accent);
  color: white;
}

.confirmation {
  margin: 0;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0.8rem;
}

.confirmation div {
  background: #f5f6fa;
  padding: 0.7rem;
  border-radius: 8px;
}

dt {
  color: var(--muted);
  font-size: 0.8rem;
}

dd {
  margin: 0.25rem 0 0;
  font-weight: 600;
}

.result {
  display: grid;
  gap: 0.4rem;
}
</style>
