<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import type { Quiz, QuizAttemptResult } from '@/types/tutor'

const props = defineProps<{ quiz: Quiz; result: QuizAttemptResult }>()

const questions = computed(() => new Map(props.quiz.questions.map((question) => [question.id, question])))

function choiceText(questionId: string, choiceId: string) {
  return questions.value.get(questionId)?.choices.find((choice) => choice.id === choiceId)?.text ?? choiceId
}
</script>

<template>
  <section class="quiz-result" aria-labelledby="quiz-result-title">
    <h2 id="quiz-result-title">퀴즈 결과</h2>
    <p class="score" data-test="score">
      {{ result.questionCount }}문항 중 {{ result.score }}문항 정답 · <strong>{{ result.passed ? '통과' : '미통과' }}</strong>
    </p>

    <div class="final-feedback" data-test="final-feedback">
      <p>{{ result.finalFeedback.message }}</p>
      <p v-if="result.finalFeedback.source === 'TEMPLATE'" class="source" data-test="feedback-source">점수에 따라 정해진 안내 문구입니다.</p>
    </div>

    <div v-if="result.finalFeedback.reviewConcepts.length > 0" class="review" data-test="review-concepts">
      <h3>다시 확인할 개념</h3>
      <ul>
        <li v-for="concept in result.finalFeedback.reviewConcepts" :key="concept.id">{{ concept.name }}</li>
      </ul>
    </div>

    <ol class="items">
      <li v-for="item in result.results" :key="item.questionId" :class="item.correct ? 'correct' : 'incorrect'" :data-result="item.questionId">
        <p class="question">{{ questions.get(item.questionId)?.question ?? item.questionId }}</p>
        <p>내 답: {{ choiceText(item.questionId, item.choiceId) }} · {{ item.correct ? '정답' : '오답' }}</p>
        <p v-if="!item.correct">정답: {{ choiceText(item.questionId, item.answerId) }}</p>
        <p class="explanation">{{ item.explanation }}</p>
      </li>
    </ol>

    <RouterLink class="primary" :to="{ name: 'tutor-home' }" data-test="go-home">튜터 홈으로</RouterLink>
  </section>
</template>

<style scoped>
.quiz-result { border: 1px solid var(--line); border-radius: 16px; padding: 1.1rem; background: #fff; display: grid; gap: 0.9rem; }
h2, h3 { margin: 0; }
h3 { font-size: 1rem; }
.score { margin: 0; font-size: 1.05rem; }
.final-feedback { background: var(--tint); border-radius: 10px; padding: 0.75rem 0.9rem; }
.final-feedback p { margin: 0; }
.source { margin-top: 0.3rem !important; color: var(--muted); font-size: 0.8rem; }
.review ul { margin: 0.4rem 0 0; padding-left: 1.1rem; }
.items { margin: 0; padding-left: 1.2rem; display: grid; gap: 0.7rem; }
.items li { padding: 0.6rem 0.75rem; border-radius: 8px; border: 1px solid var(--line); }
.items li.correct { border-color: #9fd8b5; }
.items li.incorrect { border-color: #f1a9b5; }
.items p { margin: 0.2rem 0 0; }
.question { font-weight: 700; margin-top: 0 !important; }
.explanation { color: var(--muted); }
.primary { justify-self: start; padding: 0.6rem 1.2rem; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; text-decoration: none; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
</style>
