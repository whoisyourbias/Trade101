<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Answer, AnswerSpec } from '@/types/tutor'

const props = defineProps<{
  spec: AnswerSpec
  /** 화면 항목 선택형은 자료 칸에서 고른 대상을 받는다. */
  selectedTargetId?: string | null
  disabled?: boolean
  /** 단계가 바뀌면 입력을 비운다. */
  stepId: string
}>()
const emit = defineEmits<{ submit: [answer: Answer] }>()

const choiceId = ref('')
/** 숫자 입력은 v-model이 숫자로 바꿀 수 있어 문자열과 숫자를 모두 받는다. */
const numberText = ref<string | number>('')

watch(() => props.stepId, () => {
  choiceId.value = ''
  numberText.value = ''
})

const selectedLabel = computed(() => props.spec.targets?.find((target) => target.id === props.selectedTargetId)?.label ?? '')

const answer = computed<Answer | null>(() => {
  if (props.spec.type === 'SELECT') {
    return props.selectedTargetId ? { type: 'SELECT', targetId: props.selectedTargetId } : null
  }
  if (props.spec.type === 'CHOICE') return choiceId.value === '' ? null : { type: 'CHOICE', choiceId: choiceId.value }
  const text = String(numberText.value).trim()
  const value = Number(text)
  if (text === '' || !Number.isFinite(value)) return null
  return { type: 'NUMBER', value, unit: props.spec.unit ?? '' }
})

function submit() {
  if (answer.value !== null && !props.disabled) emit('submit', answer.value)
}
</script>

<template>
  <form class="answer-input" @submit.prevent="submit">
    <p v-if="spec.type === 'SELECT'" class="select-state" data-test="select-state">
      {{ selectedLabel === '' ? '위 자료에서 해당하는 칸을 눌러 고르세요.' : `고른 항목: ${selectedLabel}` }}
    </p>

    <fieldset v-else-if="spec.type === 'CHOICE'" :disabled="disabled">
      <legend>알맞은 답을 고르세요.</legend>
      <label v-for="choice in spec.choices ?? []" :key="choice.id" class="choice">
        <input v-model="choiceId" type="radio" name="tutor-choice" :value="choice.id" :data-choice="choice.id" />
        <span>{{ choice.text }}</span>
      </label>
    </fieldset>

    <label v-else class="number">
      <span>답</span>
      <input
        v-model="numberText"
        type="number"
        inputmode="decimal"
        step="any"
        :disabled="disabled"
        data-test="number-input"
      />
      <span class="unit" data-test="unit">{{ spec.unit }}</span>
    </label>

    <button type="submit" class="primary" :disabled="disabled || answer === null" data-test="submit-answer">답 제출</button>
  </form>
</template>

<style scoped>
.answer-input { display: grid; gap: 0.6rem; margin-top: 0.75rem; }
fieldset { border: 0; padding: 0; margin: 0; display: grid; gap: 0.4rem; }
legend { font-weight: 600; margin-bottom: 0.3rem; }
.choice { display: flex; gap: 0.5rem; align-items: flex-start; padding: 0.55rem 0.7rem; border: 1px solid var(--line); border-radius: 8px; cursor: pointer; }
.number { display: flex; gap: 0.5rem; align-items: center; }
.number input { width: 10rem; padding: 0.45rem 0.6rem; border: 1px solid var(--line); border-radius: 8px; font: inherit; }
.unit { font-weight: 700; }
.select-state { margin: 0; color: var(--muted); }
.primary { justify-self: start; padding: 0.55rem 1.1rem; border: 0; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; cursor: pointer; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
.primary:disabled { opacity: 0.5; cursor: default; }
</style>
