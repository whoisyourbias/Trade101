package com.trade101.domain.tutor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.dto.CheckpointResponse;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.sandbox.StepResult;
import java.util.Arrays;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.TutorialDetailResponse;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TutorialProgressServiceTest {
    private final TutorContentCatalog tutorContentCatalog = mock(TutorContentCatalog.class);
    private final TutorialProgressService tutorialProgressService = new TutorialProgressService(tutorContentCatalog);

    @Test
    @DisplayName("없는 튜토리얼을 상세 조회하면 NOT_FOUND 오류를 반환한다")
    void getTutorial_throwsNotFound_tutorialMissing() {
        // given
        when(tutorContentCatalog.findTutorial("missing")).thenReturn(Optional.empty());

        // when
        // then
        assertThatThrownBy(() -> tutorialProgressService.getTutorial("missing"))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("상세 조회는 시나리오와 INFO·ACTION 단계의 공개 필드만 순서대로 변환한다")
    void getTutorial_returnsPublicFields_tutorialPresent() {
        // given
        Step info = TutorContentFixtures.actionStep().id("info").type(StepType.INFO)
                .allowedActions(null).expected(null).solution(null).feedback(null).build();
        Tutorial tutorial = TutorContentFixtures.tutorial().steps(List.of(info, TutorContentFixtures.actionStep().build())).build();
        when(tutorContentCatalog.findTutorial(tutorial.id())).thenReturn(Optional.of(tutorial));

        // when
        TutorialDetailResponse result = tutorialProgressService.getTutorial(tutorial.id());
        JsonNode json = JsonMapper.builder().build().valueToTree(result);

        // then
        assertThat(result.id()).isEqualTo(tutorial.id());
        assertThat(result.title()).isEqualTo(tutorial.title());
        assertThat(result.scenario().initialCash()).isEqualTo(tutorial.scenario().initialCash());
        assertThat(result.scenario().stocks()).hasSize(1);
        assertThat(result.scenario().stocks().get(0).symbol()).isEqualTo("AAA");
        assertThat(result.scenario().stocks().get(0).name()).isEqualTo("가상전자");
        assertThat(result.scenario().stocks().get(0).prices()).containsExactly(10_000L, 11_000L, 9_000L, 12_000L);
        assertThat(result.steps()).extracting("id").containsExactly("info", "s1");
        assertThat(result.steps().get(0).type()).isEqualTo(StepType.INFO);
        assertThat(result.steps().get(0).allowedActions()).isNull();
        assertThat(result.steps().get(1).type()).isEqualTo(StepType.ACTION);
        assertThat(result.steps().get(1).tick()).isZero();
        assertThat(result.steps().get(1).concept()).isEqualTo(tutorial.steps().get(1).concept());
        assertThat(result.steps().get(1).instruction()).isEqualTo(tutorial.steps().get(1).instruction());
        assertThat(result.steps().get(1).allowedActions()).isEqualTo(tutorial.steps().get(1).allowedActions());
        assertThat(json.size()).isEqualTo(4);
        assertThat(json.has("quiz")).isFalse();
        for (JsonNode step : json.get("steps")) {
            assertThat(step.size()).isEqualTo(6);
            assertThat(step.has("expected")).isFalse();
            assertThat(step.has("solution")).isFalse();
            assertThat(step.has("feedback")).isFalse();
            assertThat(step.has("quiz")).isFalse();
        }
        assertThatThrownBy(() -> result.steps().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.scenario().stocks().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.scenario().stocks().get(0).prices().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.steps().get(1).allowedActions().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test
    @DisplayName("정답은 정답 문구와 적용된 잔고를 반환하고 재시도할 수 없다")
    void check_returnsCorrectFeedback_correctAction() {
        // given
        Tutorial tutorial = stubTutorial();

        // when
        CheckpointResponse result = tutorialProgressService.check(tutorial.id(), List.of(buy("s1", 1)));

        // then
        assertThat(result.result()).isEqualTo(StepResult.CORRECT);
        assertThat(result.stepId()).isEqualTo("s1");
        assertThat(result.attempt()).isEqualTo(1);
        assertThat(result.feedback()).isEqualTo(tutorial.steps().get(0).feedback().correct());
        assertThat(result.canRetry()).isFalse();
        assertThat(result.appliedSolution()).isNull();
        assertThat(result.portfolio().cash()).isEqualTo(90_000);
        assertThat(result.portfolio().holdings().get(0).quantity()).isEqualTo(1);
    }

    @Test
    @DisplayName("첫 오답은 잔고를 바꾸지 않고 오답 문구와 재시도 가능을 반환한다")
    void check_returnsIncorrectFeedback_firstWrongAction() {
        // given
        Tutorial tutorial = stubTutorial();

        // when
        CheckpointResponse result = tutorialProgressService.check(tutorial.id(), List.of(hold("s1")));

        // then
        assertThat(result.result()).isEqualTo(StepResult.INCORRECT);
        assertThat(result.attempt()).isEqualTo(1);
        assertThat(result.feedback()).isEqualTo(tutorial.steps().get(0).feedback().incorrect());
        assertThat(result.canRetry()).isTrue();
        assertThat(result.appliedSolution()).isNull();
        assertThat(result.portfolio().cash()).isEqualTo(100_000);
    }

    @Test
    @DisplayName("두 번째 오답은 소진 문구와 실제 적용한 모범 행동을 반환한다")
    void check_returnsSolution_secondWrongAction() {
        // given
        Tutorial tutorial = stubTutorial();

        // when
        CheckpointResponse result = tutorialProgressService.check(tutorial.id(), List.of(hold("s1"), hold("s1")));

        // then
        assertThat(result.result()).isEqualTo(StepResult.EXHAUSTED);
        assertThat(result.attempt()).isEqualTo(2);
        assertThat(result.feedback()).isEqualTo(tutorial.steps().get(0).feedback().exhausted());
        assertThat(result.canRetry()).isFalse();
        assertThat(result.appliedSolution().stepId()).isEqualTo("s1");
        assertThat(result.appliedSolution().action()).isEqualTo(ActionType.BUY);
        assertThat(result.appliedSolution().symbol()).isEqualTo("AAA");
        assertThat(result.appliedSolution().orderType()).isEqualTo(OrderType.MARKET);
        assertThat(result.appliedSolution().quantity()).isEqualTo(1);
        assertThat(result.appliedSolution().limitPrice()).isNull();
        assertThat(result.portfolio().cash()).isEqualTo(90_000);
    }

    @Test
    @DisplayName("잔고 부족은 사유별 고정 문구를 반환하며 시도 횟수를 소진하지 않는다")
    void check_returnsRejectionFeedback_insufficientBalance() {
        // given
        Tutorial tutorial = stubTutorial();
        SandboxAction sell = new SandboxAction("s1", ActionType.SELL, "AAA", OrderType.MARKET, 1, null);

        // when
        CheckpointResponse cash = tutorialProgressService.check(tutorial.id(), List.of(hold("s1"), buy("s1", 11)));
        CheckpointResponse quantity = tutorialProgressService.check(tutorial.id(), List.of(sell));

        // then
        assertThat(cash.result()).isEqualTo(StepResult.REJECTED);
        assertThat(cash.feedback()).isEqualTo("현금이 부족해요. 주문 금액을 줄여 보세요.");
        assertThat(cash.attempt()).isEqualTo(2);
        assertThat(cash.canRetry()).isTrue();
        assertThat(cash.appliedSolution()).isNull();
        assertThat(cash.portfolio().cash()).isEqualTo(100_000);
        assertThat(quantity.result()).isEqualTo(StepResult.REJECTED);
        assertThat(quantity.feedback()).isEqualTo("보유 수량이 부족해요. 팔 수 있는 수량을 확인해 보세요.");
        assertThat(quantity.canRetry()).isTrue();
    }

    @Test
    @DisplayName("기록 위반과 완료 뒤 추가 시도는 진행 기록 오류로 변환한다")
    void check_throwsActionLogInvalid_invalidOrAlreadyFinishedLog() {
        // given
        Tutorial tutorial = stubTutorial();
        SandboxAction sell = new SandboxAction("s2", ActionType.SELL, "AAA", OrderType.MARKET, 1, null);
        List<List<SandboxAction>> invalidLogs = Arrays.asList(null, List.of(), Arrays.asList((SandboxAction) null),
                List.of(buy("s2", 1)), List.of(buy("s1", 1), sell, sell));

        // when
        // then
        for (List<SandboxAction> actions : invalidLogs) {
            assertThatThrownBy(() -> tutorialProgressService.check(tutorial.id(), actions))
                    .isInstanceOfSatisfying(BusinessException.class,
                            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TUTOR_ACTION_LOG_INVALID));
        }
    }

    @Test
    @DisplayName("없는 튜토리얼의 체크포인트는 NOT_FOUND다")
    void check_throwsNotFound_tutorialMissing() {
        // given
        when(tutorContentCatalog.findTutorial("missing")).thenReturn(Optional.empty());

        // when
        // then
        assertThatThrownBy(() -> tutorialProgressService.check("missing", List.of(buy("s1", 1))))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    private Tutorial stubTutorial() {
        Tutorial tutorial = TutorContentFixtures.tutorial().build();
        when(tutorContentCatalog.findTutorial(tutorial.id())).thenReturn(Optional.of(tutorial));
        return tutorial;
    }

    private SandboxAction buy(String stepId, int quantity) {
        return new SandboxAction(stepId, ActionType.BUY, "AAA", OrderType.MARKET, quantity, null);
    }

    private SandboxAction hold(String stepId) {
        return new SandboxAction(stepId, ActionType.HOLD, null, null, null, null);
    }

}
