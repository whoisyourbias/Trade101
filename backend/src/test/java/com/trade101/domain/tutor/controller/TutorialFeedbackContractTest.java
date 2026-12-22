package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import com.trade101.domain.tutor.sandbox.Answer;
import com.trade101.domain.tutor.sandbox.Attempt;
import com.trade101.domain.tutor.sandbox.StepResult;
import com.trade101.domain.tutor.service.TutorialProgressService;
import com.trade101.domain.tutor.support.TutorialAssessmentFixtures;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

@Import({TestcontainersConfiguration.class, TutorialQuizBoundaryTest.QuizConfig.class})
@SpringBootTest(properties = {
        "trade101.kiwoom.app-key=test-app-key",
        "trade101.kiwoom.secret-key=test-secret-key",
        "trade101.gms.api-key="
})
class TutorialFeedbackContractTest {
    @Autowired TutorialProgressService service;

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    @DisplayName("세 답변 방식은 첫 오답에 단서만 제공하고 소진하면 정답을 공개한다")
    void check_revealsOnlyAfterExhaustion_eachAnswerType(int index) {
        // given
        var correct = TutorialAssessmentFixtures.correct();
        var wrong = TutorialAssessmentFixtures.wrong("wrong-bid").get(index);
        var log = new ArrayList<Attempt>(correct.subList(0, index));
        var detail = JsonMapper.builder().build().writeValueAsString(service.getTutorial("t25"));

        // when
        var first = service.check("t25", correct.subList(0, index + 1));
        log.add(wrong);
        var hint = service.check("t25", log);
        log.add(correct.get(index));
        var retry = service.check("t25", log);
        log.set(index + 1, wrong);
        var last = service.check("t25", log);

        // then
        assertThat(detail).doesNotContain("\"expected\"", "\"solution\"", "\"feedback\"", "\"quiz\"");
        assertThat(first.result()).isEqualTo(StepResult.CORRECT);
        assertThat(first.attempt()).isOne();
        assertThat(hint.result()).isEqualTo(StepResult.INCORRECT);
        assertThat(hint.canRetry()).isTrue();
        assertThat(hint.revealedAnswer()).isNull();
        assertThat(hint.feedback()).isNotBlank().isNotEqualTo(last.feedback());
        assertThat(retry.result()).isEqualTo(StepResult.CORRECT);
        assertThat(retry.attempt()).isEqualTo(2);
        assertThat(last.result()).isEqualTo(StepResult.EXHAUSTED);
        assertThat(last.revealedAnswer()).isEqualTo(correct.get(index).answer());
        assertThat(last.portfolio()).isEqualTo(hint.portfolio());
    }

    @Test
    @DisplayName("0의 단위를 빠뜨리면 수정 안내를 받고 같은 기록에 0주를 내면 첫 정답이다")
    void check_preservesFirstAttempt_missingNumberUnit() {
        // given
        var correct = TutorialAssessmentFixtures.correct();
        var noUnit = new Attempt.Submission("s3", new Answer(Type.NUMBER, null, null, BigDecimal.ZERO, null));
        var invalid = List.of(correct.get(0), correct.get(1), noUnit);

        // when
        assertThatThrownBy(() -> service.check("t25", invalid))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(error.getMessage()).isEqualTo("문항에 표시된 단위로 입력해 주세요.");
                });
        var corrected = service.check("t25", correct);

        // then
        assertThat(corrected.result()).isEqualTo(StepResult.CORRECT);
        assertThat(corrected.attempt()).isOne();
    }

    @Test
    @DisplayName("수치 0주는 유효하지만 누락과 두 값 제출 및 잘못된 단위는 거부한다")
    void check_rejectsMalformedInput_number() {
        // given
        var correct = TutorialAssessmentFixtures.correct();

        // when
        var result = service.check("t25", correct);

        // then
        assertThat(result.result()).isEqualTo(StepResult.CORRECT);
        for (var answer : List.of(new Answer(Type.NUMBER, null, null, null, "주"),
                new Answer(Type.NUMBER, "other", null, BigDecimal.ZERO, "주"),
                new Answer(Type.NUMBER, null, null, BigDecimal.ZERO, "원"))) {
            assertThatThrownBy(() -> service.check("t25", List.of(correct.get(0), correct.get(1),
                    new Attempt.Submission("s3", answer)))).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }
}
