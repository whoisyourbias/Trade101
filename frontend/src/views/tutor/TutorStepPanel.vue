<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { ActionType, Answer, CheckpointResult, OrderAction, Portfolio, ScenarioStock, TutorAction, TutorialStep } from '@/types/tutor'
import TutorAnswerInput from './TutorAnswerInput.vue'
import TutorOrderForm from './TutorOrderForm.vue'
import TutorPrompt from './TutorPrompt.vue'
import TutorMaterial from './materials/TutorMaterial.vue'
import { describeAnswer, describeOrder, formatWon } from './tutorFormat'

const props = defineProps<{
  step: TutorialStep
  stepIndex: number
  stepCount: number
  stocks: ScenarioStock[]
  entryPortfolio: Portfolio | null
  lastResult: CheckpointResult | null
  inputError: string
  /** 진행을 유지한 채 다시 시도할 수 있는 실패 안내 */
  retryError: string
  pending: boolean
  canAdvance: boolean
  isLastStep: boolean
}>()
const emit = defineEmits<{ submit: [action: TutorAction]; advance: []; retry: [] }>()

const selectedTargetId = ref<string | null>(null)
watch(() => props.step.id, () => { selectedTargetId.value = null })

const actionOrder: ActionType[] = ['BUY', 'SELL', 'HOLD']
const allowedActions = computed(() => actionOrder.filter((action) => props.step.allowedActions?.includes(action)))
const prices = computed(() => props.stocks.map((stock) => ({ ...stock, price: stock.prices[props.step.tick] })))
const isPractice = computed(() => props.step.type !== 'INFO')
const showInput = computed(() => isPractice.value && !props.canAdvance)

const typeLabels = { INFO: '안내', ACTION: '주문 실습', ANSWER: '자료 읽기' } as const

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
  return solution === undefined || solution === null ? null : describeOrder(solution, props.stocks)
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
    <div
      class="progress-track"
      role="progressbar"
      aria-label="튜토리얼 진행"
      aria-valuemin="0"
      :aria-valuemax="stepCount"
      :aria-valuenow="stepIndex + 1"
      :aria-valuetext="`${stepCount}단계 중 ${stepIndex + 1}단계`"
    ><span :style="{ width: `${((stepIndex + 1) / stepCount) * 100}%` }" /></div>

    <header>
      <ul class="prices" aria-label="현재 가격">
        <li v-for="stock in prices" :key="stock.symbol">
          <span>{{ stock.name }}</span><strong>{{ stock.price === undefined ? '-' : formatWon(stock.price) }}</strong>
        </li>
      </ul>
      <div class="instruction">
        <p data-test="progress">{{ stepIndex + 1 }} / {{ stepCount }} 단계, {{ typeLabels[step.type] }}</p>
        <h2 id="step-instruction" tabindex="-1"><TutorPrompt :text="step.instruction" :info="step.type === 'INFO'" /></h2>
      </div>
    </header>

    <div class="columns" :class="{ ordering: step.type === 'ACTION' }">
      <div class="reference">
        <TutorMaterial
          v-if="step.type === 'ANSWER' && step.material"
          :material="step.material"
          :portfolio="entryPortfolio"
          :stocks="stocks"
          :targets="step.answerSpec?.type === 'SELECT' && showInput ? step.answerSpec.targets : undefined"
          :selected="selectedTargetId"
          :disabled="pending"
          @select="selectedTargetId = $event"
        />
        <slot />
      </div>

      <div class="work">
        <div v-if="lastResult" class="feedback" :class="lastResult.result.toLowerCase()" role="status" data-test="feedback">
          <strong>{{ resultLabels[lastResult.result] }}</strong>
          <p>{{ lastResult.feedback }}</p>
          <p v-if="revealed" data-test="revealed">정답: {{ revealed }}</p>
          <p v-if="applied" data-test="applied">적용된 모범 행동: {{ applied }}</p>
          <p v-if="lastResult.result === 'INCORRECT'" class="hint">단서를 보고 한 번 더 제출할 수 있어요.</p>
          <p v-if="lastResult.result === 'REJECTED'" class="hint">주문을 고쳐 다시 제출하세요. 시도 횟수는 줄지 않았어요.</p>
        </div>

        <template v-if="showInput">
          <p v-if="inputError" class="input-error" role="alert" data-test="input-error">{{ inputError }}</p>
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
        </template>

        <div v-if="retryError" class="retry-error" role="alert" data-test="retry-error">
          <p>{{ retryError }}</p>
          <p class="hint">지금까지의 진행은 그대로 남아 있어요.</p>
          <button type="button" class="primary" :disabled="pending" data-test="retry" @click="emit('retry')">다시 시도</button>
        </div>

        <button v-else-if="canAdvance" type="button" class="primary" :disabled="pending" data-test="advance" @click="emit('advance')">
          {{ isLastStep ? '완료하고 퀴즈 풀기' : '다음 단계' }}
        </button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.progress-track { height: 6px; background: var(--line); }
.progress-track span { display: block; height: 100%; background: var(--accent); }
header { display: flex; align-items: center; gap: 1.25rem 3rem; padding: 1.25rem 1.5rem; border-bottom: 1px solid var(--line); }
.prices { display: flex; flex-wrap: wrap; flex: none; max-width: 50%; gap: 0.75rem 2rem; list-style: none; margin: 0; padding: 0; }
.prices li { display: grid; }
.prices span, .instruction p { color: var(--muted); font-size: 0.85rem; }
.instruction { flex: 1; min-width: 0; }
.prices strong { font-size: clamp(1.6rem, 3.6vw, 2.5rem); line-height: 1.15; letter-spacing: -0.05em; }
h2 { margin: 0.15rem 0 0; font-size: 1.3rem; line-height: 1.45; }
.columns { display: grid; grid-template-columns: minmax(0, 1fr) 21rem; }
.reference { min-width: 0; display: grid; grid-template-columns: minmax(0, 1fr); align-content: start; gap: 1.5rem; padding: 1.5rem; }
.work { display: grid; align-content: start; gap: 1rem; padding: 1.5rem; border-left: 1px solid var(--line); }
.feedback { border-radius: 8px; padding: 0.75rem 0.9rem; background: var(--tint); }
.feedback p { margin: 0.3rem 0 0; }
.feedback.correct { background: #eaf7ef; }
.feedback.exhausted { background: #fff6e6; }
.feedback.rejected, .feedback.incorrect { background: #fdeff1; }
.hint { color: var(--muted); font-size: 0.85rem; }
.retry-error { display: grid; gap: 0.6rem; }
.retry-error p { margin: 0; }
.retry-error p:first-child, .input-error { color: #b42043; font-weight: 600; }
.primary { padding: 0.8rem 1.2rem; border: 0; background: var(--accent); color: #fff; font-weight: 700; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
@media (max-width: 860px) {
  header { display: grid; }
  .prices { max-width: none; }
  .columns { grid-template-columns: 1fr; }
  .work { border-left: 0; border-top: 1px solid var(--line); }
  .ordering .work { grid-row: 1; border-top: 0; border-bottom: 1px solid var(--line); }
}
</style>
