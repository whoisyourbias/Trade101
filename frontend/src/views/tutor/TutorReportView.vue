<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { ApiError } from '@/api/errors'
import { generateReport, getLatestReport } from '@/api/tutor'
import type { LearningReport } from '@/types/tutor'
import TutorReportEvaluation from './TutorReportEvaluation.vue'
import { describeTutorError, reportNotEligibleCode } from './tutorErrors'

type ReportState = 'IDLE' | 'GENERATING' | 'SUCCESS' | 'NOT_ELIGIBLE' | 'FAILED'

const router = useRouter()
const state = ref<ReportState>('IDLE')
const report = shallowRef<LearningReport | null>(null)
const message = ref('')
let controller: AbortController | undefined

const dateFormat = new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'short' })

function handleFailure(error: unknown) {
  const notice = describeTutorError(error, 'report')
  if (notice.action === 'login') {
    void router.replace({ name: 'login', query: { next: 'tutor-report' } })
    return
  }
  // 오류 상태에서는 이전 리포트 내용을 보여 주지 않는다.
  report.value = null
  message.value = notice.message
  state.value = error instanceof ApiError && error.code === reportNotEligibleCode ? 'NOT_ELIGIBLE' : 'FAILED'
}

async function loadLatest() {
  controller = new AbortController()
  try {
    const latest = await getLatestReport(controller.signal)
    if (latest !== null && state.value === 'IDLE') {
      report.value = latest
      state.value = 'SUCCESS'
    }
  } catch {
    // 이전 리포트 조회 실패는 생성 요청을 막지 않는다.
  }
}

async function generate() {
  if (state.value === 'GENERATING') return
  controller?.abort()
  controller = new AbortController()
  const signal = controller.signal
  state.value = 'GENERATING'
  message.value = ''
  try {
    report.value = await generateReport(signal)
    state.value = 'SUCCESS'
  } catch (error) {
    if (signal.aborted) return
    handleFailure(error)
  }
}

onMounted(loadLatest)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <main class="tutor-report">
    <RouterLink class="back" :to="{ name: 'tutor-home' }">← 튜터 홈</RouterLink>
    <header>
      <div>
        <h1>AI 학습 리포트</h1>
        <p v-if="state === 'SUCCESS' && report" data-test="generated-at">기준 시각 {{ dateFormat.format(new Date(report.generatedAt)) }}</p>
        <p v-else>지금까지의 튜토리얼과 퀴즈 기록으로 혼자 할 수 있는 것, 도움이 필요했던 것, 다시 확인할 것을 정리해요.</p>
      </div>
      <button type="button" :class="{ primary: !report }" :disabled="state === 'GENERATING'" data-test="generate" @click="generate">
        {{ state === 'GENERATING' ? '리포트를 만드는 중…' : report ? '최신 기록으로 다시 만들기' : '리포트 만들기' }}
      </button>
    </header>

    <p v-if="state === 'GENERATING'" class="surface state" role="status" data-test="generating">
      학습 기록을 분석해 리포트를 만들고 있어요. 잠시만 기다려 주세요.
    </p>

    <section v-else-if="state === 'NOT_ELIGIBLE' || state === 'FAILED'" class="surface state error" role="alert" :data-test="state === 'NOT_ELIGIBLE' ? 'not-eligible' : 'failed'">
      <p>{{ message }}</p>
      <RouterLink v-if="state === 'NOT_ELIGIBLE'" :to="{ name: 'tutor-home' }">튜토리얼 고르러 가기</RouterLink>
    </section>

    <TutorReportEvaluation v-else-if="state === 'SUCCESS' && report" class="surface" :evaluation="report.evaluation" :concept-names="report.conceptNames">
      <section v-for="section in report.sections" :key="section.key" class="section" :data-section="section.key">
        <h2>{{ section.title }}</h2>
        <p>{{ section.body }}</p>
      </section>
    </TutorReportEvaluation>

    <p v-else class="surface state" data-test="idle">아직 만든 리포트가 없어요. 버튼을 누르면 지금까지의 기록으로 리포트를 만들어요.</p>
  </main>
</template>

<style scoped>
.tutor-report { display: grid; gap: 1rem; }
.back { justify-self: start; color: var(--muted); }
header { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 1rem; }
header p { color: var(--muted); font-size: 0.9rem; }
.primary { border-color: var(--accent); background: var(--accent); color: #fff; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
.state { padding: 1.25rem; }
.state.error p { margin-bottom: 0.6rem; color: #b42043; font-weight: 600; }
.section + .section { margin-top: 0.9rem; }
.section h2 { margin: 0; color: var(--accent); font-size: 0.9rem; }
/* 줄 길이는 읽기 편한 폭으로 제한한다. */
.section p { max-width: 72ch; font-size: 1.05rem; line-height: 1.6; white-space: pre-line; }
</style>
