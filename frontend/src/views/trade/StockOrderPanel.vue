<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
import { ApiError } from '@/api/errors'
import { placeOrder, unknownOrderMessage } from '@/api/order'
import { orderStatusLabels, useOrderStore } from '@/stores/order'
import type { OrderSide, PlaceOrderRequest } from '@/types/order'

const props = defineProps<{ stockCode: string; stockName: string; side: OrderSide }>()
const emit = defineEmits<{ close: [] }>()

type Stage = 'EDIT' | 'CONFIRM' | 'SUBMITTING' | 'ACCEPTED' | 'REJECTED' | 'MARKET_CLOSED' | 'PROCESSING' | 'UNKNOWN' | 'ERROR'
const stage = ref<Stage>('EDIT')
const orderType = ref<'LIMIT' | 'MARKET'>('LIMIT')
const quantity = ref('')
const price = ref('')
const quantityError = ref('')
const priceError = ref('')
const confirmed = ref<PlaceOrderRequest>()
const orderNumber = ref('')
const message = ref('')
const errorAction = ref<'retry' | 'edit' | 'login' | 'connection'>()
let idempotencyKey: string | undefined
let disposed = false
const orders = useOrderStore()
const releaseOrders = orders.acquire()

onUnmounted(() => {
  disposed = true
  releaseOrders()
})

const liveOrder = computed(() => stage.value === 'ACCEPTED' ? orders.latest(orderNumber.value) : undefined)

const sideLabel = computed(() => props.side === 'BUY' ? '매수' : '매도')
const number = new Intl.NumberFormat('ko-KR')
const validationMessage = '1~999999999999 사이의 정수를 입력해 주세요.'

function validAmount(value: string) {
  return value.length > 0 && !/[^0-9]/.test(value) && Number(value) >= 1 && Number(value) <= 999999999999
}

function selectType(next: 'LIMIT' | 'MARKET') {
  if (stage.value !== 'EDIT') return
  orderType.value = next
  if (next === 'MARKET') {
    price.value = ''
    priceError.value = ''
  }
}

function confirm() {
  if (stage.value !== 'EDIT') return
  quantityError.value = validAmount(quantity.value) ? '' : validationMessage
  priceError.value = orderType.value === 'LIMIT' && !validAmount(price.value) ? validationMessage : ''
  if (quantityError.value || priceError.value) return

  const base = { stockCode: props.stockCode, quantity: Number(quantity.value) }
  const request: PlaceOrderRequest = orderType.value === 'LIMIT'
    ? { ...base, orderType: 'LIMIT', price: Number(price.value) }
    : { ...base, orderType: 'MARKET' }
  const previous = confirmed.value
  if (previous && (previous.stockCode !== request.stockCode || previous.quantity !== request.quantity
    || previous.orderType !== request.orderType || previous.price !== request.price)) {
    idempotencyKey = undefined
  }
  confirmed.value = request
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
    ? error.message : '주문 요청을 처리하지 못했습니다.'
  errorAction.value = undefined
  stage.value = 'ERROR'

  if (code === 'AUTH_REQUIRED' && status === 401) {
    errorAction.value = 'login'
  } else if (((code === 'KIWOOM_CONNECTION_REQUIRED' || code === 'KIWOOM_IP_UNREGISTERED') && status === 403)
    || (code === 'KIWOOM_CREDENTIAL_INVALID' && status === 400)) {
    errorAction.value = 'connection'
  } else if (!sent) {
    message.value = '주문을 전송하지 못했습니다. 다시 제출해 주세요.'
    errorAction.value = 'retry'
  } else if ((code === 'CSRF_INVALID' && status === 403) || (code === 'KIWOOM_RATE_LIMIT' && status === 429)
    || (code === 'KIWOOM_UPSTREAM_ERROR' && status === 502)) {
    errorAction.value = 'retry'
  } else if (code === 'INVALID_INPUT' && status === 400) {
    errorAction.value = 'edit'
  } else if (code === 'ORDER_REJECTED' && status === 422) {
    stage.value = 'REJECTED'
  } else if (code === 'ORDER_MARKET_CLOSED' && status === 422) {
    stage.value = 'MARKET_CLOSED'
  } else if (code === 'ORDER_PROCESSING' && status === 409) {
    stage.value = 'PROCESSING'
    message.value = '주문을 처리 중입니다. 주문 내역을 확인해 주세요.'
  } else if (code === 'IDEMPOTENCY_KEY_CONFLICT' && status === 409) {
    message.value = '같은 요청 키에 다른 주문 내용이 사용되었습니다.'
  } else {
    stage.value = 'UNKNOWN'
    message.value = unknownOrderMessage
  }
}

async function submit() {
  const request = confirmed.value
  if (stage.value !== 'CONFIRM' || !request) return
  stage.value = 'SUBMITTING'
  let sent = false
  try {
    idempotencyKey ??= crypto.randomUUID()
    const result = await placeOrder(props.side, request, idempotencyKey, () => { sent = true })
    if (disposed) return
    orderNumber.value = result.orderNumber
    stage.value = 'ACCEPTED'
  } catch (error) {
    if (!disposed) handleFailure(error, sent)
  }
}

function retry() {
  if (stage.value === 'ERROR' && errorAction.value === 'retry') stage.value = 'CONFIRM'
}
</script>

<template>
  <section class="order-panel surface" aria-label="주문 패널" :aria-busy="stage === 'SUBMITTING'">
    <div class="panel-heading">
      <h2 :class="side === 'BUY' ? 'gain' : 'loss'">{{ sideLabel }} 주문</h2>
      <p class="stock-identity"><strong>{{ stockName }}</strong> <span>{{ stockCode }} · KRX</span></p>
    </div>

    <form v-if="stage === 'EDIT'" novalidate @submit.prevent="confirm">
      <fieldset>
        <legend>주문 유형</legend>
        <div class="order-types">
          <button type="button" :aria-pressed="orderType === 'LIMIT'" @click="selectType('LIMIT')">지정가</button>
          <button type="button" :aria-pressed="orderType === 'MARKET'" @click="selectType('MARKET')">시장가</button>
        </div>
      </fieldset>
      <div class="order-fields">
        <label>
          수량 (주)
          <input v-model="quantity" type="text" inputmode="numeric" autocomplete="off" required
            :aria-invalid="Boolean(quantityError)" :aria-describedby="quantityError ? 'order-quantity-error' : undefined"
            @input="quantityError = ''" />
          <span v-if="quantityError" id="order-quantity-error" role="alert">{{ quantityError }}</span>
        </label>
        <label v-if="orderType === 'LIMIT'">
          가격 (원)
          <input v-model="price" type="text" inputmode="numeric" autocomplete="off" required
            :aria-invalid="Boolean(priceError)" :aria-describedby="priceError ? 'order-price-error' : undefined"
            @input="priceError = ''" />
          <span v-if="priceError" id="order-price-error" role="alert">{{ priceError }}</span>
        </label>
      </div>
      <div class="actions">
        <button type="button" @click="close">닫기</button>
        <button type="submit" class="primary">주문 확인</button>
      </div>
    </form>

    <template v-else-if="(stage === 'CONFIRM' || stage === 'SUBMITTING') && confirmed">
      <dl class="confirmation">
        <div><dt>종목</dt><dd>{{ stockName }} ({{ confirmed.stockCode }})</dd></div>
        <div><dt>주문 방향</dt><dd>{{ sideLabel }}</dd></div>
        <div><dt>주문 유형</dt><dd>{{ confirmed.orderType === 'LIMIT' ? '지정가' : '시장가' }}</dd></div>
        <div><dt>수량</dt><dd>{{ number.format(confirmed.quantity) }}주</dd></div>
        <div v-if="confirmed.orderType === 'LIMIT'"><dt>가격</dt><dd>{{ number.format(confirmed.price) }}원</dd></div>
      </dl>
      <p v-if="stage === 'SUBMITTING'" role="status">주문 응답을 기다리는 중입니다.</p>
      <div class="actions">
        <button type="button" :disabled="stage === 'SUBMITTING'" @click="close">닫기</button>
        <button type="button" :disabled="stage === 'SUBMITTING'" @click="edit">수정</button>
        <button type="button" class="primary" :disabled="stage === 'SUBMITTING'" @click="submit">최종 제출</button>
      </div>
    </template>

    <template v-else>
      <div v-if="stage === 'ACCEPTED'" role="status" class="result">
        <strong>주문 접수</strong>
        <p>주문이 접수되었습니다.</p>
        <p>주문번호 <strong>{{ orderNumber }}</strong></p>
        <dl v-if="liveOrder" class="live-status" data-testid="live-order-status">
          <div><dt>상태</dt><dd>{{ orderStatusLabels[liveOrder.status] }}</dd></div>
          <div>
            <dt>누적 체결</dt>
            <dd>{{ liveOrder.cumulativeFilledQuantity === null ? '—' : `${number.format(liveOrder.cumulativeFilledQuantity)}주` }}</dd>
          </div>
          <div>
            <dt>잔량</dt>
            <dd>{{ liveOrder.remainingQuantity === null ? '—' : `${number.format(liveOrder.remainingQuantity)}주` }}</dd>
          </div>
        </dl>
      </div>
      <div v-else class="result" :role="stage === 'PROCESSING' ? 'status' : 'alert'">
        <strong v-if="stage === 'REJECTED'">주문 거절</strong>
        <strong v-else-if="stage === 'MARKET_CLOSED'">장 마감</strong>
        <strong v-else-if="stage === 'PROCESSING'">주문 처리 중</strong>
        <strong v-else-if="stage === 'UNKNOWN'">결과 미확인</strong>
        <strong v-else>주문 오류</strong>
        <p>{{ message }}</p>
      </div>
      <div class="actions">
        <button type="button" @click="close">닫기</button>
        <button v-if="stage === 'REJECTED'" type="button" class="primary" @click="edit">다시 주문</button>
        <button v-if="stage === 'ERROR' && errorAction === 'edit'" type="button" @click="edit">조건 수정</button>
        <button v-if="stage === 'ERROR' && errorAction === 'retry'" type="button" class="primary" @click="retry">다시 제출</button>
        <RouterLink v-if="stage === 'ERROR' && errorAction === 'login'" :to="{ name: 'login' }">로그인</RouterLink>
        <RouterLink v-if="stage === 'ERROR' && errorAction === 'connection'" :to="{ name: 'kiwoom-connection' }">모의투자 연결 설정</RouterLink>
        <RouterLink v-if="stage === 'ACCEPTED' || stage === 'PROCESSING' || stage === 'UNKNOWN'" :to="{ name: 'trade' }"
          data-testid="order-history-link">주문 내역 보기</RouterLink>
      </div>
    </template>
  </section>
</template>

<style scoped>
.order-panel { padding: clamp(.9rem, 2vw, 1.5rem); margin-bottom: 1rem; display: grid; gap: 1rem; }
.panel-heading { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: .5rem; }
h2 { font-size: 1.15rem; margin: 0; }
.stock-identity span { color: var(--muted); font-size: .85rem; margin-left: .4rem; }
form { display: grid; gap: .9rem; }
fieldset { border: 0; padding: 0; margin: 0; min-width: 0; }
legend { font-size: .85rem; font-weight: 600; margin-bottom: .4rem; }
.order-types, .actions { display: flex; flex-wrap: wrap; gap: .5rem; align-items: center; }
.order-types button[aria-pressed=true] { background: var(--tint); border-color: var(--accent); color: var(--accent); }
.order-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .8rem; }
label { display: grid; align-content: start; gap: .4rem; font-size: .85rem; font-weight: 600; }
input { width: 100%; padding: .65rem; font-size: 1rem; font-weight: 400; }
input[aria-invalid=true] { border-color: var(--rise); }
.actions { justify-content: flex-end; }
.actions a { color: var(--accent); font-weight: 600; font-size: .9rem; }
.primary { background: var(--accent); border-color: var(--accent); color: white; }
.primary:hover:not(:disabled) { background: #4028a5; color: white; }
.confirmation { margin: 0; display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 9rem), 1fr)); gap: .8rem; }
.confirmation div { background: #f5f6fa; padding: .7rem; border-radius: 8px; }
dt { color: var(--muted); font-size: .8rem; }
dd { margin: .25rem 0 0; font-weight: 600; }
.result { display: grid; gap: .4rem; }
.live-status { margin: .4rem 0 0; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: .6rem; }
.live-status div { background: #f5f6fa; padding: .6rem; border-radius: 8px; }
@media (max-width: 560px) {
  .order-fields { grid-template-columns: 1fr; }
  .actions button { flex: 1; }
}
</style>
