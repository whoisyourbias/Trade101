<script setup lang="ts">
import { computed, ref } from 'vue'
import { RouterLink } from 'vue-router'
import type { Quiz, QuizAnswer } from '@/types/tutor'
import type { TutorErrorNotice } from './tutorErrors'
import TutorPrompt from './TutorPrompt.vue'

const props = defineProps<{ quiz: Quiz; pending: boolean; error: TutorErrorNotice | null }>()
const emit = defineEmits<{ submit: [answers: QuizAnswer[]] }>()

const selected = ref<Record<string, string>>({})
const complete = computed(() => props.quiz.questions.every((question) => selected.value[question.id] !== undefined))

function submit() {
  if (!complete.value || props.pending) return
  emit('submit', props.quiz.questions.map((question) => ({ questionId: question.id, choiceId: selected.value[question.id] ?? '' })))
}
</script>

<template>
  <form class="surface tutor-quiz" @submit.prevent="submit">
    <h2>완료 퀴즈</h2>
    <p class="intro">튜토리얼에서 익힌 개념을 확인해 보세요. 모든 문항에 답해야 제출할 수 있어요.</p>
    <fieldset v-for="(question, index) in quiz.questions" :key="question.id" :disabled="pending" :data-question="question.id">
      <legend>
        <span class="question"><span>{{ index + 1 }}. </span><TutorPrompt :text="question.question" /></span>
      </legend>
      <label v-for="choice in question.choices" :key="choice.id" class="choice">
        <input v-model="selected[question.id]" type="radio" :name="`quiz-${question.id}`" :value="choice.id" :data-choice="`${question.id}:${choice.id}`" />
        <span>{{ choice.text }}</span>
      </label>
    </fieldset>
    <p v-if="error" class="error" role="alert" data-test="quiz-error">{{ error.message }}</p>
    <RouterLink v-if="error?.action === 'home'" :to="{ name: 'tutor-home' }">튜터 홈으로</RouterLink>
    <button type="submit" class="primary" :disabled="!complete || pending" data-test="submit-quiz">제출하고 결과 보기</button>
  </form>
</template>

<style scoped>
.tutor-quiz { padding: 1.5rem; display: grid; gap: 0.9rem; }
h2 { margin: 0; }
.intro { margin: 0; color: var(--muted); }
fieldset { min-width: 0; border: 0; padding: 0; margin: 0; display: grid; gap: 0.4rem; }
legend { max-width: 100%; font-weight: 700; margin-bottom: 0.35rem; line-height: 1.5; }
.question { display: flex; gap: 0.4rem; align-items: baseline; font-size: 1.125rem; }
.question > span:first-child { flex: none; white-space: nowrap; }
.choice { display: flex; gap: 0.5rem; align-items: flex-start; padding: 0.55rem 0.7rem; border: 1px solid var(--line); border-radius: 8px; cursor: pointer; }
.error { margin: 0; color: #b42043; font-weight: 600; }
.primary { justify-self: start; padding: 0.6rem 1.2rem; border: 0; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; cursor: pointer; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
.primary:disabled { opacity: 0.5; cursor: default; }
</style>
