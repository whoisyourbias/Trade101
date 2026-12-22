<script setup lang="ts">
import type { TutorialStep } from '@/types/tutor'
import { isAnswerAction } from '@/types/tutor'
import type { StepAttempt } from './useTutorialSession'
import { describeAnswer, describeAppliedAction, actionLabels, formatShares, formatWon, orderTypeLabels } from './tutorFormat'

defineProps<{ steps: TutorialStep[]; stepIndex: number; records: Record<string, StepAttempt[]> }>()

const resultLabels = { CORRECT: '정답', INCORRECT: '오답', EXHAUSTED: '정답 공개', REJECTED: '거절' } as const

function describeAttempt(attempt: StepAttempt, step: TutorialStep): string {
  const { action } = attempt
  if (isAnswerAction(action)) return describeAnswer(action.answer, step.answerSpec)
  if (action.action === 'HOLD') return '관망'
  const parts = [action.symbol ?? '', actionLabels[action.action]]
  if (action.orderType !== undefined) parts.push(orderTypeLabels[action.orderType])
  if (action.limitPrice !== undefined) parts.push(formatWon(action.limitPrice))
  if (action.quantity !== undefined) parts.push(formatShares(action.quantity))
  return parts.join(' ')
}
</script>

<template>
  <nav class="step-history" aria-label="단계 진행">
    <p class="progress" data-test="progress">{{ stepIndex + 1 }} / {{ steps.length }} 단계</p>
    <ol>
      <li v-for="(step, index) in steps.slice(0, stepIndex + 1)" :key="step.id" :class="{ current: index === stepIndex, done: index < stepIndex }">
        <details v-if="index < stepIndex && step.type !== 'INFO'" :data-test="`history-${step.id}`">
          <summary>{{ index + 1 }}. {{ step.instruction }}</summary>
          <ul>
            <li v-for="(attempt, order) in records[step.id] ?? []" :key="order">
              <strong>{{ order + 1 }}회 · {{ resultLabels[attempt.result.result] }}</strong> — {{ describeAttempt(attempt, step) }}
              <p>{{ attempt.result.feedback }}</p>
              <p v-if="attempt.result.revealedAnswer">정답: {{ describeAnswer(attempt.result.revealedAnswer, step.answerSpec) }}</p>
              <p v-if="attempt.result.appliedSolution">적용된 모범 행동: {{ describeAppliedAction(attempt.result.appliedSolution) }}</p>
            </li>
          </ul>
        </details>
        <span v-else>{{ index + 1 }}. {{ step.instruction }}</span>
      </li>
      <!-- 아직 도달하지 않은 단계는 이후 가격 변화 같은 시나리오를 미리 드러내지 않도록 개수만 보인다. -->
      <li v-if="stepIndex + 1 < steps.length" class="upcoming" data-test="upcoming">남은 단계 {{ steps.length - stepIndex - 1 }}개</li>
    </ol>
  </nav>
</template>

<style scoped>
.step-history { border: 1px solid var(--line); border-radius: 12px; padding: 0.9rem; background: #fff; }
.progress { margin: 0 0 0.5rem; font-weight: 700; color: var(--accent); }
ol { margin: 0; padding-left: 0; list-style: none; display: grid; gap: 0.35rem; font-size: 0.88rem; }
ol > li { color: var(--muted); overflow-wrap: anywhere; }
ol > li.current { color: var(--ink); font-weight: 700; }
ol > li.done { color: var(--ink); }
summary { cursor: pointer; }
.upcoming { color: var(--muted); }
details ul { margin: 0.35rem 0 0.5rem; padding-left: 1rem; }
details p { margin: 0.15rem 0 0; color: var(--muted); }
</style>
