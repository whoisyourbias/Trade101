<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { ActionType, Answer, CheckpointResult, OrderAction, Portfolio, ScenarioStock, TutorAction, TutorialStep } from '@/types/tutor'
import TutorAnswerInput from './TutorAnswerInput.vue'
import TutorOrderForm from './TutorOrderForm.vue'
import TutorMaterial from './materials/TutorMaterial.vue'
import { describeAnswer, describeAppliedAction, formatWon } from './tutorFormat'

const props = defineProps<{
  step: TutorialStep
  stocks: ScenarioStock[]
  entryPortfolio: Portfolio | null
  lastResult: CheckpointResult | null
  inputError: string
  pending: boolean
  canAdvance: boolean
  isLastStep: boolean
}>()
const emit = defineEmits<{ submit: [action: TutorAction]; advance: [] }>()

const selectedTargetId = ref<string | null>(null)
watch(() => props.step.id, () => { selectedTargetId.value = null })

const actionOrder: ActionType[] = ['BUY', 'SELL', 'HOLD']
const allowedActions = computed(() => actionOrder.filter((action) => props.step.allowedActions?.includes(action)))
const prices = computed(() => props.stocks.map((stock) => ({ ...stock, price: stock.prices[props.step.tick] })))
const isPractice = computed(() => props.step.type !== 'INFO')
const showInput = computed(() => isPractice.value && !props.canAdvance)

const resultLabels = {
  CORRECT: '정답이에요',
  INCORRECT: '다시 생각해 보세요',
  EXHAUSTED: '정답을 확인하세요',
  REJECTED: '주문이 거절되었어요',
} as const

const revealed = computed(() => {
  const answer = props.lastResult?.revealedAnswer
  return answer === undefined || answer === null ? null : describeAnswer(answer, props.step.answerSpec)
})
const applied = computed(() => {
  const solution = props.lastResult?.appliedSolution
  return solution === undefined || solution === null ? null : describeAppliedAction(solution)
})

function submitAnswer(answer: Answer) {
  emit('submit', { stepId: props.step.id, answer })
}

function submitOrder(action: OrderAction) {
  emit('submit', action)
}
</script>

<template>
  <section class="step-panel" aria-labelledby="step-instruction">
    <p class="type">{{ step.type === 'INFO' ? '안내' : step.type === 'ACTION' ? '주문 실습' : '자료 읽기' }}</p>
    <h2 id="step-instruction">{{ step.instruction }}</h2>

    <ul class="prices" aria-label="현재 가격">
      <li v-for="stock in prices" :key="stock.symbol">
        <span>{{ stock.name }}</span><strong>{{ stock.price === undefined ? '-' : formatWon(stock.price) }}</strong>
      </li>
    </ul>

    <TutorMaterial
      v-if="step.type === 'ANSWER' && step.material"
      :material="step.material"
      :portfolio="entryPortfolio"
      :targets="step.answerSpec?.type === 'SELECT' && showInput ? step.answerSpec.targets : undefined"
      :selected="selectedTargetId"
      :disabled="pending"
      @select="selectedTargetId = $event"
    />

    <template v-if="showInput">
      <TutorAnswerInput
        v-if="step.type === 'ANSWER' && step.answerSpec"
        :step-id="step.id"
        :spec="step.answerSpec"
        :selected-target-id="selectedTargetId"
        :disabled="pending"
        @submit="submitAnswer"
      />
      <TutorOrderForm
        v-else-if="step.type === 'ACTION'"
        :step-id="step.id"
        :allowed-actions="allowedActions"
        :stocks="stocks"
        :tick="step.tick"
        :disabled="pending"
        @submit="submitOrder"
      />
      <p v-if="inputError" class="input-error" role="alert" data-test="input-error">{{ inputError }}</p>
    </template>

    <div v-if="lastResult" class="feedback" :class="lastResult.result.toLowerCase()" role="status" data-test="feedback">
      <strong>{{ resultLabels[lastResult.result] }}</strong>
      <p>{{ lastResult.feedback }}</p>
      <p v-if="revealed" data-test="revealed">정답: {{ revealed }}</p>
      <p v-if="applied" data-test="applied">적용된 모범 행동: {{ applied }}</p>
      <p v-if="lastResult.result === 'INCORRECT'" class="hint">단서를 보고 한 번 더 제출할 수 있어요.</p>
      <p v-if="lastResult.result === 'REJECTED'" class="hint">주문을 고쳐 다시 제출하세요. 시도 횟수는 줄지 않았어요.</p>
    </div>

    <button v-if="canAdvance" type="button" class="primary" :disabled="pending" data-test="advance" @click="emit('advance')">
      {{ isLastStep ? '완료하고 퀴즈 풀기' : '다음 단계' }}
    </button>
  </section>
</template>

<style scoped>
.step-panel { border: 1px solid var(--line); border-radius: 16px; padding: 1.1rem; background: #fff; display: grid; gap: 0.85rem; }
.type { margin: 0; color: var(--accent); font-weight: 700; font-size: 0.85rem; }
h2 { margin: 0; font-size: 1.15rem; line-height: 1.5; }
.prices { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: 0.5rem; }
.prices li { display: flex; gap: 0.5rem; padding: 0.35rem 0.75rem; background: var(--tint); border-radius: 999px; font-size: 0.9rem; }
.feedback { border-radius: 10px; padding: 0.75rem 0.9rem; background: var(--tint); }
.feedback p { margin: 0.3rem 0 0; }
.feedback.correct { background: #eaf7ef; }
.feedback.exhausted { background: #fff6e6; }
.feedback.rejected, .feedback.incorrect { background: #fdeff1; }
.hint { color: var(--muted); font-size: 0.85rem; }
.input-error { margin: 0; color: #b42043; font-weight: 600; }
.primary { justify-self: start; padding: 0.6rem 1.2rem; border: 0; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; cursor: pointer; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
.primary:disabled { opacity: 0.5; }
</style>
