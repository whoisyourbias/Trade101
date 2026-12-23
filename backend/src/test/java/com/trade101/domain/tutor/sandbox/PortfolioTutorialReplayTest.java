package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.content.model.AnswerSpec;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class PortfolioTutorialReplayTest {
    @ParameterizedTest(name = "{0}")
    @MethodSource("portfolioAnswers")
    @DisplayName("포트폴리오 튜토리얼에 수업별 답을 순서대로 제출하면 모든 실습이 정답이고 완료된다")
    void replay_judgesAnswersCorrect_portfolioTutorial(String tutorialId, List<Answer> answers) {
        // given
        TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));
        Tutorial tutorial = catalog.findTutorial(tutorialId).orElseThrow();
        List<Attempt> history = historyFor(tutorial, answers);

        // when
        var result = new TutorialSandbox().replay(tutorial, history);

        // then
        assertThat(result.outcomes()).hasSize(history.size())
                .extracting(StepOutcome::result).containsOnly(StepResult.CORRECT);
        assertThat(result.allPracticesFinished()).isTrue();
    }

    @Test
    @DisplayName("자산 그래프 수업은 주문 없이 답변 세 건만으로 완료된다")
    void replay_completesWithoutOrders_answerOnlyTutorial() {
        // given
        TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));
        Tutorial tutorial = catalog.findTutorial("tutorial-4-3").orElseThrow();
        List<Attempt> history = historyFor(tutorial, graphAnswers());

        // when
        var result = new TutorialSandbox().replay(tutorial, history);

        // then
        assertThat(history).hasSize(3).noneMatch(SandboxAction.class::isInstance);
        assertThat(result.allPracticesFinished()).isTrue();
    }

    private List<Attempt> historyFor(Tutorial tutorial, List<Answer> answers) {
        List<Attempt> history = new ArrayList<>();
        var submitted = answers.iterator();
        for (Step step : tutorial.steps()) {
            if (step.type() == StepType.ACTION) {
                history.add(step.solution());
            } else if (step.type() == StepType.ANSWER) {
                history.add(new Attempt.Submission(step.id(), submitted.next()));
            }
        }
        assertThat(submitted.hasNext()).isFalse();
        return history;
    }

    private static Stream<Arguments> portfolioAnswers() {
        return Stream.of(
                Arguments.of("tutorial-4-1", List.of(choice("c"),
                        new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(360000), "원"), choice("c"))),
                Arguments.of("tutorial-4-2", List.of(choice("c"), choice("d"), choice("realized"), choice("d"))),
                Arguments.of("tutorial-4-3", graphAnswers()),
                Arguments.of("tutorial-4-4", List.of(choice("c"), choice("b"), choice("a"), choice("b"), choice("c"))));
    }

    private static List<Answer> graphAnswers() {
        return List.of(choice("b"), new Answer(AnswerSpec.Type.SELECT, "buy-amount", null, null, null), choice("a"));
    }

    private static Answer choice(String id) {
        return new Answer(AnswerSpec.Type.CHOICE, null, id, null, null);
    }
}
