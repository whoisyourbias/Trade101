package com.trade101.domain.tutor.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.evaluation.model.AreaEvaluation;
import com.trade101.domain.tutor.evaluation.model.ConceptEvaluation;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemEvaluation;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.ItemOutcome;
import com.trade101.domain.tutor.evaluation.model.MasteryReason;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import com.trade101.domain.tutor.evaluation.model.PracticeFinalResult;
import com.trade101.domain.tutor.evaluation.model.PracticeRecord;
import com.trade101.domain.tutor.evaluation.model.QuizRecord;
import com.trade101.domain.tutor.evaluation.model.Ratio;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RealContentEvaluationTest {
    @Test
    @DisplayName("실제 01~03을 모두 완료하고 퀴즈를 맞히면 주문 유형만 숙달하고 문항 없는 개념은 평균에서 제외한다")
    void evaluate_matchesContentContract_allPackagedItemsCorrect() {
        // given
        TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));
        List<EvaluationTarget> targets = new EvaluationTargetFactory().create(catalog).stream()
                .filter(target -> List.of("tutorial-01", "tutorial-02", "tutorial-03")
                        .contains(target.itemKey().tutorialId()))
                .toList();
        Instant completedAt = Instant.parse("2026-12-22T00:00:00Z");
        List<PracticeRecord> practices = targets.stream().filter(target -> target.itemKey().kind() == ItemKind.PRACTICE)
                .map(target -> new PracticeRecord(target.itemKey(), true, PracticeFinalResult.CORRECT, completedAt, 1))
                .toList();
        List<QuizRecord> quizzes = targets.stream().filter(target -> target.itemKey().kind() == ItemKind.QUIZ)
                .map(target -> new QuizRecord(target.itemKey(), true, completedAt, 1)).toList();
        Map<String, ExpectedCounts> counts = Map.of(
                "order-type", new ExpectedCounts(2, 3),
                "unrealized-realized-pnl", new ExpectedCounts(2, 2),
                "deposit-and-orderable-cash", new ExpectedCounts(2, 2),
                "buy-and-sell", new ExpectedCounts(1, 1),
                "order-execution", new ExpectedCounts(1, 1));

        // when
        var result = new LearningEvaluator().evaluate(new EvaluationInput(catalog.evaluationConcepts(), targets,
                practices, quizzes));

        // then
        assertThat(practices).hasSize(8);
        assertThat(quizzes).hasSize(9);
        assertThat(result.concepts()).hasSize(20);
        assertThat(result.concepts()).filteredOn(concept -> concept.progress() != null)
                .extracting(ConceptEvaluation::conceptId).containsExactlyInAnyOrderElementsOf(counts.keySet());
        for (ConceptEvaluation concept : result.concepts()) {
            assertThat(concept.firstTryAccuracy()).isNull();
            assertThat(concept.retrySuccessRate()).isNull();
            ExpectedCounts expected = counts.get(concept.conceptId());
            if (expected == null) {
                assertThat(concept.progress()).isNull();
                assertThat(concept.finalAccuracy()).isNull();
                assertThat(concept.status()).isEqualTo(MasteryStatus.NOT_STARTED);
                assertThat(concept.reasons()).containsExactly(MasteryReason.NO_EVALUATION_ITEMS);
                assertThat(concept.judgedIndependentItemCount()).isZero();
                assertThat(concept.correctQuizCount()).isZero();
                assertThat(concept.items()).isEmpty();
                continue;
            }
            int assignedCount = expected.practices() + expected.quizzes();
            assertThat(concept.progress()).isEqualTo(Ratio.of(assignedCount, assignedCount));
            assertThat(concept.finalAccuracy()).isEqualTo(Ratio.of(expected.quizzes(), expected.quizzes()));
            assertThat(concept.judgedIndependentItemCount()).isEqualTo(expected.quizzes());
            assertThat(concept.correctQuizCount()).isEqualTo(expected.quizzes());
            assertThat(concept.items()).hasSize(assignedCount);
            assertThat(concept.items()).filteredOn(item -> item.itemKey().kind() == ItemKind.PRACTICE)
                    .hasSize(expected.practices()).allMatch(ItemEvaluation::guided)
                    .extracting(ItemEvaluation::outcome).containsOnly(ItemOutcome.GUIDED_DONE);
            assertThat(concept.items()).filteredOn(item -> item.itemKey().kind() == ItemKind.QUIZ)
                    .hasSize(expected.quizzes()).noneMatch(ItemEvaluation::guided)
                    .extracting(ItemEvaluation::outcome).containsOnly(ItemOutcome.QUIZ_CORRECT);
            boolean mastered = concept.conceptId().equals("order-type");
            assertThat(concept.status()).isEqualTo(mastered ? MasteryStatus.MASTERED : MasteryStatus.IN_PROGRESS);
            assertThat(concept.reasons()).containsExactly(mastered
                    ? MasteryReason.ALL_CONDITIONS_MET : MasteryReason.INSUFFICIENT_INDEPENDENT_ITEMS);
        }
        assertThat(result.areas()).extracting(AreaEvaluation::area).containsExactly(LearningArea.values());
        for (AreaEvaluation area : result.areas()) {
            assertThat(area.progressPercent()).isEqualTo(area.area() == LearningArea.CHART ? null : 100);
            assertThat(area.conceptIds()).containsExactlyElementsOf(result.concepts().stream()
                    .filter(concept -> concept.area() == area.area()).map(ConceptEvaluation::conceptId).toList());
        }
        assertThat(result.overallProgressPercent()).isEqualTo(100);
        assertThat(result.overallFirstTryAccuracy()).isNull();
        assertThat(result.overallRetrySuccessRate()).isNull();
    }

    private record ExpectedCounts(int practices, int quizzes) {
    }
}
