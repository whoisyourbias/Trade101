<script setup lang="ts">
import { computed } from 'vue'
import { learningAreaLabels, type EvaluationReason, type LearningEvaluation, type MasteryStatus, type Ratio } from '@/types/tutor'

/** #172 평가 결과를 그대로 보여 준다. 수치는 서버의 percent를 쓰고 화면에서 다시 계산하지 않는다. */
const props = defineProps<{ evaluation: LearningEvaluation; conceptNames: Record<string, string> }>()

const statusLabels: Record<MasteryStatus, string> = { NOT_STARTED: '미학습', IN_PROGRESS: '학습 중', MASTERED: '숙달' }
const reasonLabels: Record<EvaluationReason, string> = {
  NO_EVALUATION_ITEMS: '평가할 문항이 아직 없어요',
  NOT_STARTED: '아직 수행한 문항이 없어요',
  ALL_CONDITIONS_MET: '숙달 조건을 모두 충족했어요',
  PROGRESS_INCOMPLETE: '아직 풀지 않은 문항이 있어요',
  FINAL_ACCURACY_NOT_PERFECT: '최종적으로 틀린 문항이 있어요',
  INSUFFICIENT_INDEPENDENT_ITEMS: '혼자 푼 평가 문항이 3개보다 적어요',
  NO_CORRECT_QUIZ: '맞힌 완료 퀴즈가 아직 없어요',
}

/** 평가 대상이 없는 개념은 평균에서 빠져 진척도가 높게 보일 수 있어 개수를 함께 알린다(#172). */
const unassessedCount = computed(() => props.evaluation.concepts.filter((concept) => concept.progress === null).length)

function percentText(value: number | null, emptyLabel: string) {
  return value === null ? emptyLabel : `${value}%`
}

function ratioText(ratio: Ratio | null, emptyLabel: string) {
  return ratio === null ? emptyLabel : `${ratio.percent}% (${ratio.numerator}/${ratio.denominator})`
}
</script>

<template>
  <section class="evaluation" aria-label="학습 현황">
    <div class="summary">
      <p class="overall" data-test="overall">
        <span>전체 진척도</span>
        <strong :class="{ none: evaluation.overallProgressPercent === null }">{{ percentText(evaluation.overallProgressPercent, '평가 대상 없음') }}</strong>
      </p>
      <div><slot /></div>
    </div>

    <ul class="areas">
      <li v-for="area in evaluation.areas" :key="area.area" :data-area="area.area">
        <span>{{ learningAreaLabels[area.area] }}</span>
        <span class="track" aria-hidden="true"><i :style="{ width: `${area.progressPercent ?? 0}%` }" /></span>
        <strong :class="{ none: area.progressPercent === null }">{{ percentText(area.progressPercent, '평가 대상 없음') }}</strong>
      </li>
    </ul>
    <p v-if="unassessedCount > 0" class="notice" data-test="unassessed">
      평가 문항이 아직 없는 개념 {{ unassessedCount }}개는 진척도 계산에서 빠져 있어요. 100%여도 모든 학습을 마쳤다는 뜻은 아니에요.
    </p>

    <div class="table-scroll">
      <table>
        <thead>
          <tr><th scope="col" class="name">개념</th><th scope="col">진척도</th><th scope="col">최종 정답률</th><th scope="col">상태</th><th scope="col" class="name">판정 이유</th></tr>
        </thead>
        <tbody>
          <tr v-for="concept in evaluation.concepts" :key="concept.conceptId" :data-concept="concept.conceptId">
            <th scope="row" class="name">{{ conceptNames[concept.conceptId] ?? concept.conceptId }}</th>
            <td data-test="progress">{{ ratioText(concept.progress, '평가 대상 없음') }}</td>
            <td data-test="accuracy">{{ ratioText(concept.finalAccuracy, '평가 전') }}</td>
            <td><span class="status" :class="concept.status.toLowerCase()">{{ statusLabels[concept.status] }}</span></td>
            <td class="name" data-test="reasons">{{ concept.reasons.map((reason) => reasonLabels[reason] ?? reason).join(' · ') }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>

<style scoped>
.evaluation { overflow: hidden; }
.summary { display: flex; align-items: center; gap: 1.25rem 3rem; padding: 1.5rem; border-bottom: 1px solid var(--line); }
.overall { flex: none; }
.overall span { display: block; color: var(--muted); font-size: 0.85rem; }
.overall strong { color: var(--accent); font-size: clamp(2.4rem, 5vw, 3.4rem); line-height: 1.1; letter-spacing: -0.05em; }
.overall .none { color: var(--muted); font-size: 1.3rem; letter-spacing: inherit; }
.areas { list-style: none; margin: 0; padding: 1.25rem 1.5rem 0; display: grid; grid-template-columns: repeat(auto-fit, minmax(9.5rem, 1fr)); gap: 1.25rem; }
.areas li { display: grid; gap: 0.4rem; font-size: 0.88rem; }
.areas strong { font-size: 1.05rem; }
.areas .none { color: var(--muted); font-size: 0.88rem; font-weight: 400; }
.track { height: 8px; border-radius: 4px; background: var(--line); overflow: hidden; }
.track i { display: block; height: 100%; background: var(--accent); }
.notice { padding: 0.9rem 1.5rem 1.25rem; color: var(--muted); font-size: 0.85rem; }
.table-scroll { overflow-x: auto; margin-top: 1.25rem; }
.notice + .table-scroll { margin-top: 0; }
table { width: 100%; border-collapse: collapse; }
thead { color: var(--muted); font-size: 0.84rem; background: #f7f8fc; }
th, td { padding: 0.85rem 1rem; border-top: 1px solid #eceef5; text-align: right; white-space: nowrap; }
tr > :first-child { padding-left: 1.5rem; }
.name { text-align: left; white-space: normal; }
.status { color: var(--muted); }
.status.mastered { color: #1f7a45; font-weight: 700; }
.status.in_progress { color: var(--accent); font-weight: 700; }
@media (max-width: 680px) { .summary { display: grid; } }
</style>
