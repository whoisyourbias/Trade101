package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.sandbox.StepFinalResult;
import com.trade101.domain.tutor.sandbox.TutorialAttempts;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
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
        var quizzes = lessons.stream().collect(Collectors.toMap(Tutorial::id,
                t -> t.quiz().questions().stream().map(Question::concept).collect(Collectors.toSet())));

        // when
        var counts = ConceptCoverage.inspect(catalog, Set.copyOf(expected),
                CurriculumExpectations.AREAS, AREAS);
        var gaps = CurriculumAssertions.missingQuizPairs(quizzes);

        // then
        assertThat(lessons).extracting(Tutorial::id).containsExactlyElementsOf(expected);
        assertThat(catalog.tutorialsInOrder()).extracting(Tutorial::id)
                .doesNotContain("tutorial-01", "tutorial-02", "tutorial-03");
        assertThat(gaps).isEmpty();
        assertThat(counts).hasSize(15);
        counts.forEach((id, count) -> assertThat(count.complete()).as("%s %s", id, count).isTrue());
        var chart = ConceptCoverage.inspect(catalog, Set.copyOf(expected),
                CurriculumExpectations.AREAS, Set.of(LearningArea.CHART));
        assertThat(chart.keySet()).containsExactlyInAnyOrder("volume", "candlestick", "moving-average");
    }

    @Test
    @DisplayName("포트폴리오 연결 후 5개 영역 18개 수업과 계좌 수업만의 5개 개념을 확인한다")
    void inspect_checksPortfolioSeparately_portfolioConnected() {
        // given
        var catalog = catalog();
        var lessons = catalog.tutorialsInOrder();
        var portfolio = lessons.stream().filter(t -> t.area() == LearningArea.PORTFOLIO).toList();
        assumeFalse(portfolio.isEmpty(), "#173 포트폴리오 수업 연결 전");
        var ids = portfolio.stream().map(Tutorial::id).collect(Collectors.toSet());

        // when
        var counts = ConceptCoverage.inspect(catalog, ids, CurriculumExpectations.AREAS,
                Set.of(LearningArea.PORTFOLIO));

        // then
        assertThat(lessons).hasSize(18).extracting(Tutorial::area)
                .containsOnly(LearningArea.BASIC, LearningArea.ORDER, LearningArea.SETTLEMENT,
                        LearningArea.PORTFOLIO, LearningArea.CHART);
        assertThat(portfolio).extracting(Tutorial::id, Tutorial::order)
                .containsExactly(tuple("tutorial-4-1", 401), tuple("tutorial-4-2", 402),
                        tuple("tutorial-4-3", 403), tuple("tutorial-4-4", 404));
        assertThat(counts.keySet()).containsExactlyInAnyOrder("holdings", "market-value",
                "average-price", "unrealized-realized-pnl", "return-rate");
        counts.forEach((id, count) -> assertThat(count.complete()).as("%s %s", id, count).isTrue());
    }
}
