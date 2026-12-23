<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { learningAreaLabels } from '@/types/tutor'
import TutorIntroVideo from './TutorIntroVideo.vue'
import TutorLeaveDialog from './TutorLeaveDialog.vue'
import TutorPortfolio from './TutorPortfolio.vue'
import TutorQuiz from './TutorQuiz.vue'
import TutorQuizResult from './TutorQuizResult.vue'
import TutorStepHistory from './TutorStepHistory.vue'
import TutorStepPanel from './TutorStepPanel.vue'
import { introVideoFor } from './introVideo'
import { isPractice } from './tutorActions'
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

const video = ref<InstanceType<typeof TutorIntroVideo>>()
const replay = ref<HTMLButtonElement>()
const board = ref<HTMLElement>()
const videoMode = ref<'intro' | 'review' | 'closed'>('intro')
const media = computed(() => {
  if (!detail.value || phase.value !== 'PRACTICE') return null
  const first = steps.value.findIndex(isPractice)
  if (first < 0 || stepIndex.value < first) return null
  return introVideoFor(detail.value.id)
})
const watching = computed(() => media.value !== null && videoMode.value !== 'closed')

// 안내 단계가 먼저 나오는 수업은 첫 실습에 진입할 때만 영상을 연다.
watch(detail, () => { videoMode.value = 'intro' })
watch(guard.confirming, (confirming) => {
  if (confirming && watching.value) video.value?.pause()
})

watch(watching, async (visible) => {
  if (!visible) return
  await nextTick()
  video.value?.focus()
})

async function closeVideo() {
  const reviewing = videoMode.value === 'review'
  videoMode.value = 'closed'
  await nextTick()
  if (reviewing) replay.value?.focus()
  else board.value?.querySelector<HTMLElement>('#step-instruction')?.focus()
}

function escapeVideo() {
  if (watching.value && !document.fullscreenElement && !guard.confirming.value) void closeVideo()
}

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
  <main class="tutor-tutorial" @keydown.esc="escapeVideo">
    <div class="context">
      <RouterLink class="back" :to="{ name: 'tutor-home' }">← 수업 목록</RouterLink>
      <span v-if="detail && media">{{ learningAreaLabels[detail.area] }} <b>/</b> {{ detail.id.replace(/^tutorial-/, '') }}</span>
    </div>

    <p v-if="phase === 'LOADING'" class="surface state" role="status">튜토리얼을 불러오는 중입니다.</p>

    <section v-else-if="phase === 'ERROR' && fatalError" class="surface state error" role="alert" data-test="fatal-error">
      <p>{{ fatalError.message }}</p>
      <button v-if="fatalError.action === 'restart' || fatalError.action === 'retry'" type="button" class="primary" @click="session.start()">
        {{ fatalError.action === 'restart' ? '처음부터 다시 시작' : '다시 시도' }}
      </button>
      <RouterLink v-else-if="fatalError.action === 'home'" :to="{ name: 'tutor-home' }">튜터 홈으로</RouterLink>
    </section>

    <template v-else-if="detail">
      <header :class="{ watching }">
        <h1>{{ detail.title }}</h1>
        <button v-if="watching" class="restart" type="button" aria-label="영상 처음부터 재생" @click="video?.restart()">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 10a9 9 0 1 1 1.5 8M3 4v6h6"/></svg>
          처음부터
        </button>
        <button v-else-if="media" ref="replay" type="button" class="replay" :disabled="pending" @click="videoMode = 'review'">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 4h16q2 0 2 2v12q0 2-2 2H4q-2 0-2-2V6q0-2 2-2ZM10 9l5 3-5 3Z"/></svg>
          개념 영상 다시 보기
        </button>
      </header>

      <TutorIntroVideo v-if="media" ref="video" :media="media" :title="detail.title"
        :visible="watching" :reviewing="videoMode === 'review'" @close="closeVideo" />

      <!-- 다시 보기 중에도 입력값·주문 확인 상태와 이전 단계 기록을 유지한다. -->
      <div v-if="phase === 'PRACTICE' && currentStep" v-show="!watching" ref="board" class="surface board">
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
.tutor-tutorial { display: grid; grid-template-columns: minmax(0, 1fr); gap: 1rem; }
.context, header, header button { display: flex; align-items: center; }
.context, header { justify-content: space-between; gap: .7rem; flex-wrap: wrap; }
.context { color: var(--muted); font-size: .92rem; font-weight: 600; }
.context b { margin: 0 .4rem; color: #9a9db1; }
header.watching h1 { font-size: clamp(1.5rem, 3vw, 2.15rem); font-weight: 800; }
header button { gap: .45rem; color: var(--accent); }
.restart { background: transparent; border: 0; color: var(--muted); padding-inline: 0; }
header svg { width: 1.15rem; height: 1.15rem; stroke: currentColor; fill: none; stroke-width: 1.8; stroke-linejoin: round; stroke-linecap: round; }
.back { color: var(--muted); text-decoration: none; }
h1 { margin: 0; font-size: 1.4rem; }
.board { overflow: hidden; }
.state { padding: 1.5rem; }
.state.error p { margin: 0 0 0.75rem; color: #b42043; font-weight: 600; }
.primary { padding: 0.55rem 1.1rem; border: 0; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; cursor: pointer; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
</style>
