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
import com.trade101.domain.tutor.support.ArchivedHistoryFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class ActiveCurriculumEvaluationTest {
    private static final Instant START = Instant.parse("2026-12-22T00:00:00Z");
    private final TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));
    private final EvaluationTargetFactory factory = new EvaluationTargetFactory();
    private final List<EvaluationTarget> targets = factory.create(catalog);

    private static Stream<Arguments> lessonHistories() {
        return Stream.of(
                Arguments.of(ArchivedHistoryFixtures.IDS, List.of("tutorial-2-3", "tutorial-2-5")),
                Arguments.of(List.of("tutorial-01"), List.of("tutorial-1-1")),
                Arguments.of(List.of("tutorial-02"), List.of("tutorial-4-2")),
                Arguments.of(List.of("tutorial-03"), List.of("tutorial-3-1")));
    }

    @ParameterizedTest(name = "{0} 이력 유무에 따른 {1} 평가")
    @MethodSource("lessonHistories")
    @DisplayName("재배정된 보관 이력은 신규 학습 전후 모두 평가 결과를 바꾸지 않는다")
    void evaluate_ignoresArchivedRows_beforeAndAfterLessons(List<String> archivedIds, List<String> activeIds) {
        // given
        var archived = factory.create(CurriculumCatalog.archive()).stream()
                .filter(target -> archivedIds.contains(target.itemKey().tutorialId())).toList();
        var current = targets.stream().filter(target -> activeIds.contains(target.itemKey().tutorialId())).toList();
        var combined = new ArrayList<>(archived);
        combined.addAll(current);

        // when
        var before = evaluate(List.of(), List.of());
        var after = evaluate(current, List.of());

        // then
        assertThat(archived).extracting(target -> target.itemKey().tutorialId()).containsAll(archivedIds);
        assertThat(current).extracting(target -> target.itemKey().tutorialId()).containsAll(activeIds);
        assertThat(after).isNotEqualTo(before);
        assertThat(evaluate(archived, List.of())).isEqualTo(before);
        assertThat(evaluate(combined, List.of())).isEqualTo(after);
    }

    @Test
    @DisplayName("같은 수업의 교체 전 실습과 퀴즈 이력은 새 문항의 진척도와 정답률에 반영되지 않는다")
    void evaluate_ignoresPreviousVersions_revisedQuestions() {
        // given
        var revised = targets.stream().filter(target -> target.itemKey().itemId().matches(".+-r[0-9a-f]{12}")).toList();
        var previous = revised.stream().map(target -> {
            var key = target.itemKey();
            var oldKey = new ItemKey(key.tutorialId(), key.kind(), key.itemId().replaceFirst("-r[0-9a-f]{12}$", ""));
            return new EvaluationTarget(oldKey, target.conceptId(), false);
        }).toList();

        // when
        var oldHistory = evaluate(previous, List.of());
        var currentHistory = evaluate(revised, List.of());

        // then
        assertThat(previous).extracting(EvaluationTarget::itemKey).contains(
                new ItemKey("tutorial-1-1", ItemKind.PRACTICE, "s1"),
                new ItemKey("tutorial-1-1", ItemKind.QUIZ, "q1"));
        assertThat(oldHistory).isEqualTo(evaluate(List.of(), List.of()));
        assertThat(currentHistory.overallProgressPercent()).isPositive();
    }

    @Test
    @DisplayName("정정과 취소는 마지막 퀴즈 오답으로 숙달이 해제되고 다시 맞히면 회복된다")
    void evaluate_tracksLatestQuiz_afterPassingWithOneError() {
        // given
        var lesson = catalog.findTutorial("tutorial-2-5").orElseThrow();
        var key = new ItemKey(lesson.id(), ItemKind.QUIZ, lesson.quiz().questions().get(2).id());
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
