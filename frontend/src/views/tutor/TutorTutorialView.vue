<script setup lang="ts">
import { computed, onBeforeUnmount, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import TutorLeaveDialog from './TutorLeaveDialog.vue'
import TutorPortfolio from './TutorPortfolio.vue'
import TutorQuiz from './TutorQuiz.vue'
import TutorQuizResult from './TutorQuizResult.vue'
import TutorStepHistory from './TutorStepHistory.vue'
import TutorStepPanel from './TutorStepPanel.vue'
import { useLeaveGuard } from './useLeaveGuard'
import { useTutorialSession } from './useTutorialSession'

const route = useRoute()
const router = useRouter()
const tutorialId = computed(() => String(route.params.tutorialId))
const session = useTutorialSession(() => tutorialId.value)
const {
  phase, detail, steps, stepIndex, currentStep, portfolio, entryPortfolio, stepRecords, lastResult, inputError, retryError, pending,
  fatalError, canAdvance, completion, quizResult, quizError,
} = session

const isLastStep = computed(() => stepIndex.value + 1 >= steps.value.length)
/** 진행 기록이 있거나 퀴즈를 푸는 중이면 떠나기 전에 확인한다. 결과 화면과 시작 전은 제외한다. */
const guard = useLeaveGuard(() => session.hasProgress.value || phase.value === 'QUIZ')

watch(tutorialId, () => { void session.start() }, { immediate: true })
onBeforeUnmount(() => session.dispose())

watch(fatalError, (notice) => {
  if (notice?.action === 'login') {
    guard.allowLeave()
    // 튜토리얼을 연 뒤에 만료됐으면 로그인 화면이 진행을 이어 갈 수 없다고 알린다.
    const expired = detail.value === null ? {} : { expired: '1' }
    void router.replace({ name: 'login', query: { next: 'tutor-tutorial', tutorialId: tutorialId.value, ...expired } })
  }
})
</script>

<template>
  <main class="tutor-tutorial">
    <RouterLink class="back" :to="{ name: 'tutor-home' }">← 튜터 홈</RouterLink>

    <p v-if="phase === 'LOADING'" class="surface state" role="status">튜토리얼을 불러오는 중입니다.</p>

    <section v-else-if="phase === 'ERROR' && fatalError" class="surface state error" role="alert" data-test="fatal-error">
      <p>{{ fatalError.message }}</p>
      <button v-if="fatalError.action === 'restart' || fatalError.action === 'retry'" type="button" class="primary" @click="session.start()">
        {{ fatalError.action === 'restart' ? '처음부터 다시 시작' : '다시 시도' }}
      </button>
      <RouterLink v-else-if="fatalError.action === 'home'" :to="{ name: 'tutor-home' }">튜터 홈으로</RouterLink>
    </section>

    <template v-else-if="detail">
      <header>
        <h1>{{ detail.title }}</h1>
      </header>

      <div v-if="phase === 'PRACTICE' && currentStep" class="surface board">
        <TutorStepPanel
          :step="currentStep"
          :step-index="stepIndex"
          :step-count="steps.length"
          :stocks="detail.scenario.stocks"
          :entry-portfolio="entryPortfolio"
          :last-result="lastResult"
          :input-error="inputError"
          :retry-error="retryError"
          :pending="pending"
          :can-advance="canAdvance"
          :is-last-step="isLastStep"
          @submit="session.submit"
          @advance="session.advance"
          @retry="session.retry"
        >
          <TutorPortfolio v-if="portfolio" :portfolio="portfolio" :stocks="detail.scenario.stocks" />
        </TutorStepPanel>
        <TutorStepHistory :steps="steps" :step-index="stepIndex" :records="stepRecords" :stocks="detail.scenario.stocks" />
      </div>

      <TutorQuiz
        v-else-if="phase === 'QUIZ' && completion"
        :quiz="completion.quiz"
        :pending="pending"
        :error="quizError"
        @submit="session.answerQuiz"
      />

      <TutorQuizResult v-else-if="phase === 'RESULT' && completion && quizResult" :quiz="completion.quiz" :result="quizResult" />
    </template>
    <TutorLeaveDialog v-if="guard.confirming.value" :in-quiz="phase === 'QUIZ'" @leave="guard.leave" @stay="guard.stay" />
  </main>
</template>

<style scoped>
.tutor-tutorial { display: grid; gap: 1rem; }
.back { color: var(--muted); text-decoration: none; }
h1 { margin: 0; font-size: 1.4rem; }
.board { overflow: hidden; }
.state { padding: 1.5rem; }
.state.error p { margin: 0 0 0.75rem; color: #b42043; font-weight: 600; }
.primary { padding: 0.55rem 1.1rem; border: 0; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; cursor: pointer; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
</style>
