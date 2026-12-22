<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { getTutorHome } from '@/api/tutor'
import { learningAreaLabels, type TutorHome, type TutorialStatus } from '@/types/tutor'
import { describeTutorError } from './tutorErrors'

type Filter = 'ALL' | TutorialStatus

const route = useRoute()
const router = useRouter()
const home = shallowRef<TutorHome | null>(null)
const loading = ref(true)
const error = ref('')
let controller: AbortController | undefined

const filters: { value: Filter; label: string }[] = [
  { value: 'ALL', label: '전체' },
  { value: 'INCOMPLETE', label: '미완료' },
  { value: 'COMPLETED', label: '완료' },
]

const filter = computed<Filter>(() => {
  const status = route.query.status
  return status === 'COMPLETED' || status === 'INCOMPLETE' ? status : 'ALL'
})

/** 받은 목록의 status로만 거른다. 필터를 바꿔도 다시 요청하지 않는다(#165). */
const areas = computed(() => (home.value?.areas ?? []).map((area) => ({
  ...area,
  total: area.tutorials.length,
  tutorials: filter.value === 'ALL' ? area.tutorials : area.tutorials.filter((tutorial) => tutorial.status === filter.value),
})))
const visibleCount = computed(() => areas.value.reduce((sum, area) => sum + area.tutorials.length, 0))

function selectFilter(value: Filter) {
  void router.replace({ query: value === 'ALL' ? {} : { status: value } })
}

async function load() {
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  try {
    home.value = await getTutorHome(controller.signal)
  } catch (failure) {
    if (controller.signal.aborted) return
    home.value = null
    const notice = describeTutorError(failure, 'tutorial')
    if (notice.action === 'login') {
      void router.replace({ name: 'login', query: { next: 'tutor-home' } })
      return
    }
    error.value = '튜토리얼 목록을 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.'
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

onMounted(load)
onBeforeUnmount(() => controller?.abort())
</script>

<template>
  <main class="tutor-home">
    <header class="hero">
      <div>
        <h1>AI 튜터</h1>
        <p>가상 시나리오로 주문하고 자료를 읽으며 투자 기초 개념을 익혀요.</p>
      </div>
      <RouterLink class="report-link" :to="{ name: 'tutor-report' }" data-test="report-link">AI 학습 리포트 보기</RouterLink>
    </header>

    <div class="filters" role="group" aria-label="진행 상태 필터">
      <button
        v-for="option in filters"
        :key="option.value"
        type="button"
        :class="{ active: filter === option.value }"
        :aria-pressed="filter === option.value"
        :data-filter="option.value"
        @click="selectFilter(option.value)"
      >{{ option.label }}</button>
    </div>

    <p v-if="loading" class="state" role="status">튜토리얼 목록을 불러오는 중입니다.</p>
    <section v-else-if="error" class="state error" role="alert" data-test="home-error">
      <p>{{ error }}</p>
      <button type="button" class="primary" @click="load">다시 불러오기</button>
    </section>
    <template v-else>
      <p v-if="visibleCount === 0" class="state" data-test="empty">
        {{ filter === 'COMPLETED' ? '아직 완료한 튜토리얼이 없어요.' : filter === 'INCOMPLETE' ? '모든 튜토리얼을 완료했어요.' : '아직 준비된 튜토리얼이 없어요.' }}
      </p>
      <section v-for="area in areas" v-show="area.tutorials.length > 0" :key="area.area" class="area" :data-area="area.area">
        <h2>{{ learningAreaLabels[area.area] }}</h2>
        <ul>
          <li v-for="tutorial in area.tutorials" :key="tutorial.id" :data-tutorial="tutorial.id">
            <RouterLink :to="{ name: 'tutor-tutorial', params: { tutorialId: tutorial.id } }" class="card">
              <span class="status" :class="tutorial.status.toLowerCase()">{{ tutorial.status === 'COMPLETED' ? '완료' : '미완료' }}</span>
              <strong>{{ tutorial.title }}</strong>
              <span class="description">{{ tutorial.description }}</span>
              <span class="meta">약 {{ tutorial.estimatedMinutes }}분 · {{ tutorial.concepts.map((concept) => concept.name).join(', ') }}</span>
            </RouterLink>
          </li>
        </ul>
      </section>
    </template>
  </main>
</template>

<style scoped>
.tutor-home { display: grid; gap: 1.1rem; }
.hero { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: flex-end; gap: 1rem; }
h1 { margin: 0 0 0.3rem; }
.hero p { margin: 0; color: var(--muted); }
.report-link { padding: 0.6rem 1.1rem; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; text-decoration: none; }
.report-link:hover { background: #4028a5; color: #fff; }
.filters { display: flex; gap: 0.4rem; }
.filters button { min-height: 2.75rem; padding: 0.4rem 1rem; border-radius: 999px; border: 1px solid var(--line); background: #fff; font: inherit; cursor: pointer; }
.filters button.active { border-color: var(--accent); background: var(--tint); color: var(--accent); font-weight: 700; }
.area h2 { font-size: 1.05rem; margin: 0 0 0.6rem; }
.area ul { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(16rem, 1fr)); gap: 0.75rem; }
.card { display: grid; gap: 0.35rem; height: 100%; padding: 0.9rem; border: 1px solid var(--line); border-radius: 16px; background: #fff; color: var(--ink); text-decoration: none; }
.card:hover { border-color: var(--accent); }
.status { justify-self: start; font-size: 0.75rem; font-weight: 700; padding: 0.1rem 0.5rem; border-radius: 999px; }
.status.completed { background: #eaf7ef; color: #1f7a45; }
.status.incomplete { background: var(--tint); color: var(--accent); }
.description { color: var(--muted); font-size: 0.9rem; }
.meta { color: var(--muted); font-size: 0.8rem; }
.state { padding: 1.25rem; border: 1px solid var(--line); border-radius: 16px; background: #fff; margin: 0; }
.state.error p { margin: 0 0 0.75rem; color: #b42043; font-weight: 600; }
.primary { padding: 0.55rem 1.1rem; border: 0; border-radius: 8px; background: var(--accent); color: #fff; font-weight: 700; cursor: pointer; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
</style>
