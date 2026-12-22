package com.trade101.domain.tutor.report;

import static org.assertj.core.api.Assertions.assertThat;
import com.trade101.domain.tutor.evaluation.EvaluationTargetFactory;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.ItemOutcome;
import com.trade101.domain.tutor.evaluation.model.PracticeFinalResult;
import com.trade101.domain.tutor.evaluation.model.PracticeRecord;
import com.trade101.domain.tutor.evaluation.model.QuizRecord;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LearningHistoryReaderTest {
    @Test
    @DisplayName("회원 이력으로 만든 평가 입력은 동일한 실습·퀴즈를 직접 구성한 기존 평가 결과와 같다")
    void read_matchesEvaluator_allPackagedItems() {
        // given
        var history = ReportTestFixtures.history(1, true, false);
        var catalog = ReportTestFixtures.CATALOG;
        var targets = new EvaluationTargetFactory().create(catalog);
        var tutorialIds = catalog.tutorialsInOrder().stream().map(tutorial -> tutorial.id()).toList();
        var practices = targets.stream().filter(target -> target.itemKey().kind() == ItemKind.PRACTICE)
                .map(target -> {
                    long sequence = tutorialIds.indexOf(target.itemKey().tutorialId()) + 1L;
                    return new PracticeRecord(target.itemKey(), true, PracticeFinalResult.CORRECT,
                            ReportTestFixtures.NOW.plusSeconds(sequence), sequence);
                }).toList();
        var quizzes = targets.stream().filter(target -> target.itemKey().kind() == ItemKind.QUIZ)
                .map(target -> {
                    long sequence = tutorialIds.indexOf(target.itemKey().tutorialId()) + 1L;
                    return new QuizRecord(target.itemKey(), true,
                            ReportTestFixtures.NOW.plusSeconds(sequence), sequence);
                }).toList();
        var expected = new LearningEvaluator().evaluate(new EvaluationInput(catalog.evaluationConcepts(), targets,
                practices, quizzes));

        // when
        var actual = new LearningEvaluator().evaluate(history.evaluationInput());

        // then
        assertThat(actual).isEqualTo(expected);
        assertThat(actual.overallProgressPercent()).isEqualTo(100);
        assertThat(history.lastCompletionId()).isEqualTo((long) tutorialIds.size());
        assertThat(history.lastQuizAttemptId()).isEqualTo(history.lastCompletionId());
        assertThat(history.judgements().values()).allSatisfy(results -> assertThat(results).hasSize(1));
    }

    @Test
    @DisplayName("단계 결과가 없는 과거 회차도 퀴즈는 평가하며 미제출 회차는 오답 기록을 만들지 않는다")
    void read_keepsQuizAndSubmissionState_legacyAndUnsubmitted() {
        // given
        var legacy = ReportTestFixtures.history(1, true, true);
        var unsubmitted = ReportTestFixtures.history(2, false, false);
        var neverSubmitted = ReportTestFixtures.history(1, false, true);

        // when
        var evaluation = new LearningEvaluator().evaluate(legacy.evaluationInput());

        // then
        assertThat(legacy.evaluationInput().practiceRecords()).isEmpty();
        assertThat(legacy.evaluationInput().quizRecords()).isNotEmpty();
        assertThat(evaluation.concepts().stream().flatMap(concept -> concept.items().stream())
                .filter(item -> item.itemKey().kind() == ItemKind.QUIZ))
                .allMatch(item -> item.outcome() == ItemOutcome.QUIZ_CORRECT);
        assertThat(unsubmitted.latestCompletionIds().keySet())
                .allMatch(unsubmitted::latestRunNotSubmitted);
        assertThat(unsubmitted.evaluationInput().quizRecords()).hasSize(legacy.evaluationInput().quizRecords().size());
        assertThat(neverSubmitted.lastQuizAttemptId()).isNull();
        assertThat(neverSubmitted.evaluationInput().quizRecords()).isEmpty();
        assertThat(ReportTestFixtures.reader(List.of(), List.of(), List.of()).read(7).lastCompletionId()).isNull();
    }
}
