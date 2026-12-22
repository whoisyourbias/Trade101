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
  <section class="evaluation" aria-labelledby="evaluation-title">
    <h2 id="evaluation-title">학습 현황</h2>
    <p class="overall" data-test="overall">전체 진척도 <strong>{{ percentText(evaluation.overallProgressPercent, '평가 대상 없음') }}</strong></p>
    <p v-if="unassessedCount > 0" class="notice" data-test="unassessed">
      평가 문항이 아직 없는 개념 {{ unassessedCount }}개는 진척도 계산에서 빠져 있어요. 100%여도 모든 학습을 마쳤다는 뜻은 아니에요.
    </p>

    <ul class="areas">
      <li v-for="area in evaluation.areas" :key="area.area" :data-area="area.area">
        <span>{{ learningAreaLabels[area.area] }}</span>
        <strong>{{ percentText(area.progressPercent, '평가 대상 없음') }}</strong>
      </li>
    </ul>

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
.evaluation { border: 1px solid var(--line); border-radius: 12px; padding: 1.1rem; background: #fff; display: grid; gap: 0.75rem; }
h2 { margin: 0; font-size: 1.1rem; }
.overall { margin: 0; font-size: 1.05rem; }
.notice { margin: 0; padding: 0.6rem 0.8rem; border-radius: 8px; background: #fff6e6; font-size: 0.9rem; }
.areas { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(auto-fit, minmax(10rem, 1fr)); gap: 0.5rem; }
.areas li { display: grid; gap: 0.2rem; padding: 0.55rem 0.75rem; background: var(--tint); border-radius: 8px; font-size: 0.85rem; }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
th, td { padding: 0.45rem 0.55rem; border-bottom: 1px solid var(--line); text-align: right; white-space: nowrap; }
.name { text-align: left; white-space: normal; }
.status { font-size: 0.75rem; font-weight: 700; padding: 0.1rem 0.5rem; border-radius: 999px; background: var(--line); }
.status.mastered { background: #eaf7ef; color: #1f7a45; }
.status.in_progress { background: var(--tint); color: var(--accent); }
</style>
