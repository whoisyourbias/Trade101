<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { getTutorHome } from '@/api/tutor'
import { learningAreaLabels, type LearningArea, type TutorHome, type TutorHomeTutorial, type TutorialStatus } from '@/types/tutor'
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
const allTutorials = computed(() => (home.value?.areas ?? []).flatMap((area) => area.tutorials))
const visibleTutorials = computed(() => areas.value.flatMap((area) => area.tutorials.map((tutorial) => ({ ...tutorial, area: area.area }))))

/** 회원이 고른 튜토리얼. 목록에 없으면 맨 위 항목을 보여 주며, 따로 추천하지 않는다(FR-007). */
const selectedId = ref('')
const selected = computed<(TutorHomeTutorial & { area: LearningArea }) | undefined>(
  () => visibleTutorials.value.find((tutorial) => tutorial.id === selectedId.value) ?? visibleTutorials.value[0],
)

function filterCount(value: Filter) {
  return value === 'ALL' ? allTutorials.value.length : allTutorials.value.filter((tutorial) => tutorial.status === value).length
}

function statusLabel(status: TutorialStatus) {
  return status === 'COMPLETED' ? '완료' : '미완료'
}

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
    <p v-if="loading" class="surface state" role="status">튜토리얼 목록을 불러오는 중입니다.</p>
    <section v-else-if="error" class="surface state error" role="alert" data-test="home-error">
      <p>{{ error }}</p>
      <button type="button" class="primary" @click="load">다시 불러오기</button>
    </section>

    <div v-else class="surface board">
      <section class="list" aria-labelledby="tutor-home-title">
        <h1 id="tutor-home-title">AI 튜터</h1>
        <div class="filters" role="group" aria-label="진행 상태 필터">
          <button
            v-for="option in filters"
            :key="option.value"
            type="button"
            :aria-pressed="filter === option.value"
            :data-filter="option.value"
            @click="selectFilter(option.value)"
          >{{ option.label }} <b>{{ filterCount(option.value) }}</b></button>
        </div>

        <p v-if="visibleTutorials.length === 0" class="empty" data-test="empty">
          {{ filter === 'COMPLETED' ? '아직 완료한 튜토리얼이 없어요.' : filter === 'INCOMPLETE' ? '모든 튜토리얼을 완료했어요.' : '아직 준비된 튜토리얼이 없어요.' }}
        </p>
        <section v-for="area in areas" v-show="area.tutorials.length > 0" :key="area.area" class="area" :data-area="area.area">
          <h2>{{ learningAreaLabels[area.area] }}</h2>
          <ul>
            <li v-for="tutorial in area.tutorials" :key="tutorial.id" :data-tutorial="tutorial.id">
              <button type="button" class="item" :aria-pressed="selected?.id === tutorial.id" @click="selectedId = tutorial.id">
                <strong>{{ tutorial.title }}</strong>
                <span class="status" :class="tutorial.status.toLowerCase()">{{ statusLabel(tutorial.status) }}</span>
              </button>
            </li>
          </ul>
        </section>
        <RouterLink class="report-link" :to="{ name: 'tutor-report' }" data-test="report-link">AI 학습 리포트 보기</RouterLink>
      </section>

      <section v-if="selected" class="detail" aria-labelledby="selected-title" data-test="selected">
        <p class="detail-area">{{ learningAreaLabels[selected.area] }}</p>
        <h2 id="selected-title">{{ selected.title }}</h2>
        <p class="description">{{ selected.description }}</p>
        <dl>
          <div><dt>배우는 개념</dt><dd>{{ selected.concepts.map((concept) => concept.name).join(', ') }}</dd></div>
          <div><dt>예상 시간</dt><dd>약 {{ selected.estimatedMinutes }}분</dd></div>
          <div><dt>상태</dt><dd>{{ statusLabel(selected.status) }}</dd></div>
        </dl>
        <RouterLink class="primary start" :to="{ name: 'tutor-tutorial', params: { tutorialId: selected.id } }" data-test="start">
          {{ selected.status === 'COMPLETED' ? '다시 하기' : '튜토리얼 시작' }}
        </RouterLink>
      </section>
    </div>
  </main>
</template>

<style scoped>
.board { display: grid; grid-template-columns: minmax(18rem, 23rem) minmax(0, 1fr); min-height: 34rem; overflow: hidden; }
.list { padding: 1.5rem 0; border-right: 1px solid var(--line); }
h1, .filters, .empty, .area h2, .report-link { margin-inline: 1.5rem; }
.filters { display: flex; gap: 0.4rem; margin-block: 0.9rem 1rem; }
.filters button { min-height: 2.75rem; }
.filters [aria-pressed='true'] { color: var(--accent); background: var(--tint); }
.area { border-top: 1px solid #eceef5; padding-top: 0.75rem; }
.area h2 { margin-block: 0 0.15rem; color: var(--muted); font-size: 0.8rem; font-weight: 400; }
.area ul { list-style: none; margin: 0; padding: 0; }
.item {
  display: flex; justify-content: space-between; align-items: center; gap: 1rem; width: 100%; min-height: 2.75rem;
  padding: 0.35rem 1.5rem 0.7rem; border: 0; border-radius: 0; background: none; text-align: left; font-size: 1rem;
}
.item:hover:not(:disabled) { background: #faf9ff; }
.item[aria-pressed='true'] { background: var(--tint); box-shadow: inset 3px 0 var(--accent); padding-block: 0.6rem; }
.status { flex: none; font-size: 0.85rem; font-weight: 400; color: var(--muted); }
.status.incomplete { color: var(--accent); font-weight: 600; }
.empty { color: var(--muted); }
.report-link { display: block; margin-top: 1.25rem; padding: 0.7rem; border: 1px solid #d6d9e6; border-radius: 8px; text-align: center; font-weight: 600; }
.report-link:hover { border-color: var(--accent); }
.detail { padding: clamp(1.5rem, 5vw, 4rem); }
.detail-area { color: var(--accent); font-weight: 600; font-size: 0.9rem; }
.detail h2 { margin: 0.3rem 0 0.8rem; font-size: clamp(1.6rem, 3.4vw, 2.3rem); line-height: 1.25; letter-spacing: -0.05em; }
.description { max-width: 60ch; }
dl { display: flex; flex-wrap: wrap; gap: 1rem 2.5rem; margin: 2rem 0; padding-top: 1.5rem; border-top: 1px solid var(--line); }
dt { color: var(--muted); font-size: 0.82rem; }
dd { margin: 0.15rem 0 0; font-weight: 600; }
.primary { background: var(--accent); border: 0; border-radius: 8px; color: white; font-weight: 700; }
.primary:hover:not(:disabled) { background: #4028a5; color: white; }
.start { display: inline-block; min-width: 14rem; padding: 0.85rem 1.5rem; text-align: center; }
.state { padding: 1.25rem; }
.state.error p { margin-bottom: 0.75rem; color: #b42043; font-weight: 600; }
@media (max-width: 760px) {
  .board { grid-template-columns: 1fr; min-height: 0; }
  .list { border-right: 0; border-bottom: 1px solid var(--line); }
}
</style>
