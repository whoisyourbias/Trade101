package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.evaluation.EvaluationTargetFactory;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.sandbox.StepFinalResult;
import com.trade101.domain.tutor.sandbox.TutorialAttempts;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class PackagedCurriculumTest {
    private static final Set<LearningArea> AREAS = Set.of(LearningArea.BASIC, LearningArea.ORDER,
            LearningArea.SETTLEMENT, LearningArea.CHART);
    private static final Set<String> MIXED = Set.of("tutorial-1-1", "tutorial-2-1", "tutorial-2-4", "tutorial-3-1");

    private static TutorContentCatalog catalog() {
        return new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));
    }

    private static Stream<Tutorial> lessons() {
        return catalog().tutorialsInOrder().stream().filter(t -> AREAS.contains(t.area()));
    }

    @ParameterizedTest(name = "{index}번째 수업")
    @MethodSource("lessons")
    @DisplayName("운영 수업의 모든 실습은 첫 시도에 끝나고 답변은 진입 시점의 잔고를 그대로 유지한다")
    void replay_finishesAllPractices_correctAnswers(Tutorial lesson) {
        // given
        var sandbox = new TutorialSandbox();
        var steps = lesson.steps().stream().filter(step -> step.type() != StepType.INFO).toList();
        var log = TutorialAttempts.correct(lesson);

        // when
        var result = sandbox.replay(lesson, log);

        // then
        CurriculumAssertions.check(lesson);
        assertThat(result).isEqualTo(sandbox.replaySolutions(lesson));
        assertThat(result.allPracticesFinished()).isTrue();
        assertThat(result.firstTryCorrectCount()).isEqualTo(steps.size());
        assertThat(result.steps()).hasSize(steps.size()).extracting(StepFinalResult::finalResult)
                .containsOnly(StepFinalResult.FinalResult.CORRECT);
        assertThat(steps.stream().anyMatch(step -> step.type() == StepType.ACTION)).isEqualTo(MIXED.contains(lesson.id()));
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            var after = sandbox.replay(lesson, log.subList(0, i + 1)).portfolio();
            if (step.type() == StepType.ANSWER) {
                assertThat(after).isEqualTo(sandbox.portfolioAt(lesson, log.subList(0, i), step));
            } else if (i + 1 < steps.size() && steps.get(i + 1).tick() == step.tick()) {
                assertThat(after).isEqualTo(sandbox.portfolioAt(lesson, log.subList(0, i + 1), steps.get(i + 1)));
            }
        }
    }

    @Test
    @DisplayName("활성 수업의 순서와 개념별 최소 문항 수 및 수업별 퀴즈 조합을 독립적으로 검사한다")
    void inspect_coversEveryConcept_activeCatalog() {
        // given
        var catalog = catalog();
        var expected = CurriculumExpectations.LESSONS.stream().map(CurriculumExpectations.Lesson::id).toList();
        var lessons = catalog.tutorialsInOrder().stream().filter(t -> AREAS.contains(t.area())).toList();
        var portfolio = catalog.tutorialsInOrder().stream()
                .filter(t -> t.area() == LearningArea.PORTFOLIO).map(Tutorial::id).toList();
        var targets = new EvaluationTargetFactory().create(catalog);
        var quizzes = lessons.stream().collect(Collectors.toMap(Tutorial::id,
                t -> t.quiz().questions().stream().map(Question::concept).collect(Collectors.toSet())));

        // when
        var counts = ConceptCoverage.inspect(Set.copyOf(expected), select(targets, expected),
                catalog.evaluationConcepts(), CurriculumExpectations.AREAS, AREAS);
        var gaps = CurriculumAssertions.missingQuizPairs(quizzes);

        // then
        assertThat(lessons).extracting(Tutorial::id).containsExactlyElementsOf(expected);
        assertThat(catalog.tutorialsInOrder()).extracting(Tutorial::id)
                .doesNotContain("tutorial-01", "tutorial-02", "tutorial-03");
        assertThat(gaps).isEmpty();
        assertThat(counts).hasSize(15);
        counts.forEach((id, count) -> assertThat(count.complete()).as("%s %s", id, count).isTrue());
        var chart = ConceptCoverage.inspect(Set.copyOf(expected), select(targets, expected),
                catalog.evaluationConcepts(), CurriculumExpectations.AREAS, Set.of(LearningArea.CHART));
        assertThat(chart.keySet()).containsExactlyInAnyOrder("volume", "candlestick", "moving-average");
        if (!portfolio.isEmpty()) {
            assertThat(portfolio).hasSize(4);
            var account = ConceptCoverage.inspect(Set.copyOf(portfolio), select(targets, portfolio),
                    catalog.evaluationConcepts(), CurriculumExpectations.AREAS, Set.of(LearningArea.PORTFOLIO));
            assertThat(account).hasSize(5);
            assertThat(account.values()).allMatch(ConceptCoverage.Count::complete);
        }
    }

    private List<EvaluationTarget> select(List<EvaluationTarget> all, List<String> ids) {
        return all.stream().filter(target -> ids.contains(target.itemKey().tutorialId())).toList();
    }
}
