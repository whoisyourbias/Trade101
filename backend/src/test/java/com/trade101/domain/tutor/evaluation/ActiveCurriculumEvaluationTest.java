package com.trade101.domain.tutor.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.CurriculumCatalog;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.evaluation.model.ConceptEvaluation;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import com.trade101.domain.tutor.evaluation.model.PracticeFinalResult;
import com.trade101.domain.tutor.evaluation.model.PracticeRecord;
import com.trade101.domain.tutor.evaluation.model.QuizRecord;
import com.trade101.domain.tutor.evaluation.model.Ratio;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ActiveCurriculumEvaluationTest {
    private static final Instant START = Instant.parse("2026-12-22T00:00:00Z");
    private final TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));
    private final EvaluationTargetFactory factory = new EvaluationTargetFactory();
    private final List<EvaluationTarget> targets = factory.create(catalog);

    @Test
    @DisplayName("재배정된 보관 이력은 신규 학습 전후 모두 평가 결과를 바꾸지 않는다")
    void evaluate_ignoresArchivedRows_beforeAndAfterLessons() {
        // given
        var archived = factory.create(CurriculumCatalog.archive());
        var current = targets.stream().filter(t -> List.of("tutorial-2-3", "tutorial-2-5")
                .contains(t.itemKey().tutorialId())).toList();

        // when
        var combined = new ArrayList<>(archived);
        combined.addAll(current);

        // then
        assertThat(evaluate(archived, List.of())).isEqualTo(evaluate(List.of(), List.of()));
        assertThat(evaluate(combined, List.of())).isEqualTo(evaluate(current, List.of()));
    }

    @Test
    @DisplayName("정정과 취소는 마지막 퀴즈 오답으로 숙달이 해제되고 다시 맞히면 회복된다")
    void evaluate_tracksLatestQuiz_afterPassingWithOneError() {
        // given
        var key = new ItemKey("tutorial-2-5", ItemKind.QUIZ, "q3");
        var missed = new QuizRecord(key, false, START.plusSeconds(1), 2);
        var fixed = new QuizRecord(key, true, START.plusSeconds(2), 3);
        var current = targets.stream().filter(t -> List.of("tutorial-2-3", "tutorial-2-5")
                .contains(t.itemKey().tutorialId())).toList();

        // when
        var full = evaluate(current, List.of());
        var partial = evaluate(current, List.of(missed));
        var restored = evaluate(current, List.of(missed, fixed));

        // then
        assertThat(amendment(full).status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(amendment(partial).progress()).isEqualTo(Ratio.of(5, 5));
        assertThat(amendment(partial).finalAccuracy()).isEqualTo(Ratio.of(4, 5));
        assertThat(amendment(partial).status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(amendment(restored).finalAccuracy()).isEqualTo(Ratio.of(5, 5));
        assertThat(amendment(restored).status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(partial.concepts()).filteredOn(c -> !c.conceptId().equals("order-amend-cancel"))
                .containsExactlyElementsOf(full.concepts().stream()
                        .filter(c -> !c.conceptId().equals("order-amend-cancel")).toList());
    }

    private ConceptEvaluation amendment(LearningEvaluation result) {
        return result.concepts().stream().filter(c -> c.conceptId().equals("order-amend-cancel"))
                .findFirst().orElseThrow();
    }

    private LearningEvaluation evaluate(List<EvaluationTarget> history, List<QuizRecord> later) {
        var practices = history.stream().map(EvaluationTarget::itemKey).filter(key -> key.kind() == ItemKind.PRACTICE)
                .map(key -> new PracticeRecord(key, true, PracticeFinalResult.CORRECT, START, 1)).toList();
        var quizzes = new ArrayList<>(later);
        history.stream().map(EvaluationTarget::itemKey).filter(key -> key.kind() == ItemKind.QUIZ)
                .forEach(key -> quizzes.add(new QuizRecord(key, true, START, 1)));
        return new LearningEvaluator().evaluate(new EvaluationInput(catalog.evaluationConcepts(), targets,
                practices, quizzes));
    }
}
