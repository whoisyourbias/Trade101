<script setup lang="ts">
import type { ScenarioStock, TutorialStep } from '@/types/tutor'
import { isAnswerAction } from '@/types/tutor'
import type { StepAttempt } from './useTutorialSession'
import { describeAnswer, describeOrder } from './tutorFormat'

const props = defineProps<{ steps: TutorialStep[]; stepIndex: number; records: Record<string, StepAttempt[]>; stocks: ScenarioStock[] }>()

const resultLabels = { CORRECT: '정답', INCORRECT: '오답', EXHAUSTED: '정답 공개', REJECTED: '거절' } as const

function describeAttempt(attempt: StepAttempt, step: TutorialStep): string {
  const { action } = attempt
  return isAnswerAction(action) ? describeAnswer(action.answer, step.answerSpec) : describeOrder(action, props.stocks)
}
</script>

<template>
  <nav class="step-history" aria-label="단계 진행">
    <ol>
      <li v-for="(step, index) in steps.slice(0, stepIndex + 1)" :key="step.id" :class="{ current: index === stepIndex, done: index < stepIndex }">
        <details v-if="index < stepIndex && step.type !== 'INFO'" :data-test="`history-${step.id}`">
          <summary>{{ index + 1 }}. {{ step.instruction }}</summary>
          <ul>
            <li v-for="(attempt, order) in records[step.id] ?? []" :key="order">
              <strong>{{ order + 1 }}회 · {{ resultLabels[attempt.result.result] }}</strong> — {{ describeAttempt(attempt, step) }}
              <p>{{ attempt.result.feedback }}</p>
              <p v-if="attempt.result.revealedAnswer">정답: {{ describeAnswer(attempt.result.revealedAnswer, step.answerSpec) }}</p>
              <p v-if="attempt.result.appliedSolution">적용된 모범 행동: {{ describeOrder(attempt.result.appliedSolution, stocks) }}</p>
            </li>
          </ul>
        </details>
        <span v-else>{{ index + 1 }}. {{ index === stepIndex ? '지금 단계' : step.instruction }}</span>
      </li>
      <!-- 아직 도달하지 않은 단계는 이후 가격 변화 같은 시나리오를 미리 드러내지 않도록 개수만 보인다. -->
      <li v-if="stepIndex + 1 < steps.length" class="upcoming" data-test="upcoming">남은 단계 {{ steps.length - stepIndex - 1 }}개</li>
    </ol>
  </nav>
</template>

<style scoped>
.step-history { padding: 0.9rem 1.5rem; border-top: 1px solid var(--line); background: #f7f8fc; }
ol { margin: 0; padding-left: 0; list-style: none; display: grid; gap: 0.35rem; font-size: 0.88rem; }
ol > li { color: var(--muted); }
ol > li.current { color: var(--accent); font-weight: 700; }
ol > li.done { color: var(--ink); }
details ul { margin: 0.35rem 0 0.5rem; padding-left: 1rem; }
details p { margin: 0.15rem 0 0; color: var(--muted); }
</style>
