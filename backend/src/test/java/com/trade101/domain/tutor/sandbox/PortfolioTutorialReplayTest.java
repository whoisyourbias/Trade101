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
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class PortfolioTutorialReplayTest {
    @ParameterizedTest(name = "{0}")
    @MethodSource("portfolioAnswers")
    @DisplayName("포트폴리오 튜토리얼에 설계의 회원 답을 제출하면 모든 실습이 정답이고 완료된다")
    void replay_judgesDesignAnswersCorrect_portfolioTutorial(String tutorialId, Map<String, Answer> answers) {
        // given
        TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));
        Tutorial tutorial = catalog.findTutorial(tutorialId).orElseThrow();
        List<Attempt> history = new ArrayList<>();
        for (Step step : tutorial.steps()) {
            if (step.type() == StepType.ACTION) {
                history.add(step.solution());
            } else if (step.type() == StepType.ANSWER) {
                history.add(new Attempt.Submission(step.id(), answers.get(step.id())));
            }
        }

        // when
        var result = new TutorialSandbox().replay(tutorial, history);

        // then
        assertThat(result.outcomes()).hasSize(history.size())
                .extracting(StepOutcome::result).containsOnly(StepResult.CORRECT);
        assertThat(result.allPracticesFinished()).isTrue();
    }

    private static Stream<Arguments> portfolioAnswers() {
        return Stream.of(Arguments.of("tutorial-4-1", Map.of(
                "s5", new Answer(AnswerSpec.Type.CHOICE, null, "more-at-lower-price", null, null),
                "s7", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(360000), "원"),
                "s8", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(420000), "원"))),
                Arguments.of("tutorial-4-2", Map.of(
                        "s5", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(8000), "원"),
                        "s6", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(12000), "원"),
                        "s8", new Answer(AnswerSpec.Type.CHOICE, null, "realized", null, null),
                        "s10", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(2000), "원"))),
                Arguments.of("tutorial-4-4", Map.of(
                        "s4", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(75), "%"),
                        "s6", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(-40000), "원"),
                        "s7", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(-10), "%"),
                        "s8", new Answer(AnswerSpec.Type.CHOICE, null, "larger-loss-weight", null, null),
                        "s10", new Answer(AnswerSpec.Type.NUMBER, null, null, BigDecimal.valueOf(80), "%"))));
    }
}
