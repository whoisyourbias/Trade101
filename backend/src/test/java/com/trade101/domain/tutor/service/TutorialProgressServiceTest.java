package com.trade101.domain.tutor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.PracticeCatalog;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import com.trade101.domain.tutor.content.model.ExpectedAction;
import com.trade101.domain.tutor.content.model.IntRange;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.CheckpointResponse;
import com.trade101.domain.tutor.dto.StepPortfolioResponse;
import com.trade101.domain.tutor.dto.TutorialDetailResponse;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import com.trade101.domain.tutor.sandbox.Answer;
import com.trade101.domain.tutor.sandbox.Attempt;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.sandbox.StepFinalResult.FinalResult;
import com.trade101.domain.tutor.sandbox.StepFinalResult;
import com.trade101.domain.tutor.sandbox.StepResult;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import com.trade101.domain.tutor.support.PortfolioScenarios;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TutorialProgressServiceTest {
    private final TutorContentCatalog tutorContentCatalog = mock(TutorContentCatalog.class);
    private final TutorialCompletionRepository tutorialCompletionRepository = mock(TutorialCompletionRepository.class);
    private final TutorialStepResultRepository tutorialStepResultRepository = mock(TutorialStepResultRepository.class);
    private final Instant now = Instant.parse("2026-12-20T01:02:03Z");
    private final TutorialProgressService tutorialProgressService = new TutorialProgressService(
            tutorContentCatalog, tutorialCompletionRepository, tutorialStepResultRepository, Clock.fixed(now, ZoneOffset.UTC));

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
        assertThat(json.size()).isEqualTo(5);
        assertThat(result.area()).isEqualTo(tutorial.area());
        assertThat(json.has("quiz")).isFalse();
        for (JsonNode step : json.get("steps")) {
            assertThat(step.size()).isEqualTo(9);
            assertThat(step.has("expectedAnswer")).isFalse();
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

    @Test
    @DisplayName("단계 진입 잔고는 대상 tick의 체결과 예약 잔고를 응답으로 변환한다")
    void getStepPortfolio_returnsConvertedPortfolio_pendingOrders() {
        // given
        Step buy = TutorContentFixtures.actionStep().expected(List.of(
                new ExpectedAction(ActionType.BUY, "AAA", OrderType.LIMIT, new IntRange(1, 1), null))).build();
        Tutorial tutorial = TutorContentFixtures.tutorial().steps(List.of(buy,
                TutorContentFixtures.actionStep().id("s2").tick(1).build(),
                TutorContentFixtures.actionStep().id("s3").tick(2).build())).build();
        when(tutorContentCatalog.findTutorial(tutorial.id())).thenReturn(Optional.of(tutorial));
        List<SandboxAction> actions = List.of(new SandboxAction("s1", ActionType.BUY, "AAA", OrderType.LIMIT, 1, 9_500L));

        // when
        StepPortfolioResponse pending = tutorialProgressService.getStepPortfolio(tutorial.id(), "s2", actions);
        List<SandboxAction> finished = List.of(actions.get(0), buy("s2", 1));
        StepPortfolioResponse filled = tutorialProgressService.getStepPortfolio(tutorial.id(), "s3", finished);

        // then
        assertThat(pending.stepId()).isEqualTo("s2");
        assertThat(pending.portfolio().tick()).isEqualTo(1);
        assertThat(pending.portfolio().cash()).isEqualTo(100_000);
        assertThat(pending.portfolio().reservedCash()).isEqualTo(9_500);
        assertThat(pending.portfolio().pendingOrders()).hasSize(1);
        assertThat(pending.portfolio().pendingOrders().get(0).symbol()).isEqualTo("AAA");
        assertThat(pending.portfolio().pendingOrders().get(0).action()).isEqualTo(ActionType.BUY);
        assertThat(pending.portfolio().pendingOrders().get(0).quantity()).isEqualTo(1);
        assertThat(pending.portfolio().pendingOrders().get(0).limitPrice()).isEqualTo(9_500);
        assertThat(filled.portfolio().cash()).isEqualTo(80_000);
        assertThat(filled.portfolio().reservedCash()).isZero();
        assertThat(filled.portfolio().pendingOrders()).isEmpty();
        assertThat(filled.portfolio().holdings().get(0).symbol()).isEqualTo("AAA");
        assertThat(filled.portfolio().holdings().get(0).quantity()).isEqualTo(2);
        assertThat(filled.portfolio().holdings().get(0).reservedQuantity()).isZero();
    }

    @Test
    @DisplayName("없는 튜토리얼의 단계 진입 잔고는 NOT_FOUND다")
    void getStepPortfolio_throwsNotFound_tutorialMissing() {
        // given
        when(tutorContentCatalog.findTutorial("missing")).thenReturn(Optional.empty());

        // when
        // then
        assertThatThrownBy(() -> tutorialProgressService.getStepPortfolio("missing", "s1", List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("튜토리얼에 없는 단계 ID는 INVALID_INPUT이다")
    void getStepPortfolio_throwsInvalidInput_stepMissing() {
        // given
        Tutorial tutorial = stubTutorial();

        // when
        // then
        assertThatThrownBy(() -> tutorialProgressService.getStepPortfolio(tutorial.id(), "missing", List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    @DisplayName("단계 진입 기록 위반은 TUTOR_ACTION_LOG_INVALID로 변환한다")
    void getStepPortfolio_throwsActionLogInvalid_incompletePreviousStep() {
        // given
        Tutorial tutorial = stubTutorial();

        // when
        // then
        assertThatThrownBy(() -> tutorialProgressService.getStepPortfolio(tutorial.id(), "s2", List.of(hold("s1"))))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TUTOR_ACTION_LOG_INVALID));
    }

    @Test
    @DisplayName("완료는 첫 시도 정답 수와 소진 수를 다시 계산하고 고정 시각으로 저장한다")
    void complete_savesReplayCountsAndTime_finishedLog() {
        // given
        Tutorial tutorial = stubTutorial();
        when(tutorialCompletionRepository.save(any())).thenAnswer(invocation -> {
            TutorialCompletion saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 17L);
            return saved;
        });

        // when
        var response = tutorialProgressService.complete(7, tutorial.id(),
                List.of(buy("s1", 1), hold("s2"), hold("s2")));

        // then
        var saved = ArgumentCaptor.forClass(TutorialCompletion.class);
        verify(tutorialCompletionRepository).save(saved.capture());
        assertThat(saved.getValue().getMemberId()).isEqualTo(7);
        assertThat(saved.getValue().getTutorialId()).isEqualTo(tutorial.id());
        assertThat(saved.getValue().getFirstTryCorrectCount()).isEqualTo(1);
        assertThat(saved.getValue().getExhaustedCount()).isEqualTo(1);
        assertThat(saved.getValue().getCompletedAt()).isEqualTo(now);
        assertThat(response.firstTryCorrectCount()).isEqualTo(1);
        assertThat(response.exhaustedCount()).isEqualTo(1);
        assertThat(response.completedAt()).isEqualTo(now);
        assertThat(response.quiz().passScore()).isEqualTo(tutorial.quiz().passScore());
        assertThat(response.quiz().questions().get(0).id()).isEqualTo("q1");
    }

    @Test
    @DisplayName("빈 기록·위반 기록·미완료·마지막 잔고 부족 기록으로는 완료를 저장하지 않는다")
    void complete_doesNotSave_invalidOrIncompleteLog() {
        // given
        Tutorial tutorial = stubTutorial();
        List<List<SandboxAction>> logs = Arrays.asList(null, List.of(), List.of(buy("s2", 1)),
                List.of(buy("s1", 1)), List.of(hold("s1")), List.of(buy("s1", 11)),
                List.of(buy("s1", 1), new SandboxAction("s2", ActionType.SELL, "AAA", OrderType.MARKET, 2, null)));

        // when
        // then
        for (List<SandboxAction> actions : logs) {
            assertThatThrownBy(() -> tutorialProgressService.complete(7, tutorial.id(), actions))
                    .isInstanceOfSatisfying(BusinessException.class,
                            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TUTOR_ACTION_LOG_INVALID));
        }
        verifyNoInteractions(tutorialCompletionRepository, tutorialStepResultRepository);
    }

    @Test
    @DisplayName("없는 튜토리얼은 완료를 저장하지 않고 NOT_FOUND를 반환한다")
    void complete_throwsNotFound_tutorialMissing() {
        // given
        when(tutorContentCatalog.findTutorial("missing")).thenReturn(Optional.empty());

        // when
        // then
        assertThatThrownBy(() -> tutorialProgressService.complete(7, "missing", List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(tutorialCompletionRepository, tutorialStepResultRepository);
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


    @Test
    @DisplayName("세 답변 형식마다 첫 정답·재시도·소진을 구분하며 재전송은 차수를 늘리지 않는다")
    void check_preservesAttempts_replayedAnswers() {
        // given
        when(tutorContentCatalog.findTutorial("t25")).thenReturn(PracticeCatalog.load().findTutorial("t25"));
        var history = new ArrayList<Attempt>();
        var correct = answers("sell-price", "prior-bid", 0);
        var wrong = answers("sell-qty", "wrong-bid", 1);

        for (int i = 0; i < 3; i++) {
            // when
            history.add(wrong.get(i));
            var hint = tutorialProgressService.check("t25", history);
            assertThat(tutorialProgressService.check("t25", history)).isEqualTo(hint);
            history.add(wrong.get(i));
            var exhausted = tutorialProgressService.check("t25", history);
            history.set(i + 1, correct.get(i));
            var retry = tutorialProgressService.check("t25", history);
            assertThatThrownBy(() -> tutorialProgressService.check("t25",
                    java.util.stream.Stream.concat(history.stream(), history.stream()).toList()))
                    .isInstanceOf(BusinessException.class);
            history.remove(i);
            var first = tutorialProgressService.check("t25", history);

            // then
            assertThat(hint.canRetry()).isTrue();
            assertThat(hint.revealedAnswer()).isNull();
            assertThat(exhausted.result()).isEqualTo(StepResult.EXHAUSTED);
            assertThat(exhausted.revealedAnswer()).isEqualTo(correct.get(i).answer());
            assertThat(exhausted.appliedSolution()).isNull();
            assertThat(retry.result()).isEqualTo(StepResult.CORRECT);
            assertThat(retry.attempt()).isEqualTo(2);
            assertThat(first.attempt()).isOne();
            assertThat(first.result()).isEqualTo(StepResult.CORRECT);
        }
    }

    @Test
    @DisplayName("다섯 시도의 완료 결과는 저장된 회차에 같은 개념의 두 단계까지 따로 연결된다")
    void complete_linksFinalResults_fiveAttempts() {
        // given
        var lesson = PracticeCatalog.load().findTutorial("t25").orElseThrow();
        when(tutorContentCatalog.findTutorial("t25")).thenReturn(Optional.of(lesson));
        var correct = answers("sell-price", "prior-bid", 0);
        var wrong = answers("sell-qty", "wrong-bid", 1);
        var history = List.of(correct.get(0), wrong.get(1), correct.get(1), wrong.get(2),
                answers("sell-qty", "wrong-bid", 2).get(2));
        ArgumentCaptor<List<StepFinalResult>> results = ArgumentCaptor.captor();
        ArgumentCaptor<Long> completionIds = ArgumentCaptor.captor();
        var ids = List.of(17L, 23L).iterator();
        when(tutorialCompletionRepository.save(any())).thenAnswer(invocation -> {
            TutorialCompletion saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", ids.next());
            return saved;
        });

        // when
        assertThatThrownBy(() -> tutorialProgressService.complete(7, "t25", history.subList(0, 4)))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(tutorialCompletionRepository, tutorialStepResultRepository);
        var first = tutorialProgressService.complete(7, "t25", history);
        var second = tutorialProgressService.complete(7, "t25", history);

        // then
        verify(tutorialStepResultRepository, times(2)).saveAll(completionIds.capture(), results.capture());
        assertThat(completionIds.getAllValues()).containsExactly(17L, 23L);
        assertThat(List.of(first.completionId(), second.completionId())).containsExactly(17L, 23L);
        assertThat(List.of(first, second)).allSatisfy(response -> {
            assertThat(response.completedAt()).isEqualTo(now);
            assertThat(response.firstTryCorrectCount()).isOne();
            assertThat(response.exhaustedCount()).isOne();
        });
        assertThat(results.getAllValues()).allSatisfy(steps -> {
            assertThat(steps).containsExactly(
                    new StepFinalResult("s1", StepType.ANSWER, "order-type", false, true, FinalResult.CORRECT),
                    new StepFinalResult("s2", StepType.ANSWER, "order-type", false, false, FinalResult.CORRECT),
                    new StepFinalResult("s3", StepType.ANSWER, "order-amend-cancel", false, false, FinalResult.EXHAUSTED));
            assertThatThrownBy(steps::clear).isInstanceOf(UnsupportedOperationException.class);
        });
    }

    @Test
    @DisplayName("예약 수량 초과로 거절된 매도를 빼고 남은 네 주를 팔면 첫 시도 정답 한 건을 남긴다")
    void complete_countsOnlyValidSale_reservedQuantity() {
        // given
        var buy = buy("buy", 10);
        var reserve = new SandboxAction("reserve", ActionType.SELL, "AAA", OrderType.LIMIT, 6, 12000L);
        var rejected = new SandboxAction("sell", ActionType.SELL, "AAA", OrderType.MARKET, 5, null);
        var sell = new SandboxAction("sell", ActionType.SELL, "AAA", OrderType.MARKET, 4, null);
        var lesson = TutorContentFixtures.tutorial().steps(List.of(
                orderStep(buy), orderStep(reserve), orderStep(sell))).build();
        when(tutorContentCatalog.findTutorial(lesson.id())).thenReturn(Optional.of(lesson));
        when(tutorialCompletionRepository.save(any())).thenReturn(newCompletion(17L, lesson.id()));
        ArgumentCaptor<List<StepFinalResult>> steps = ArgumentCaptor.captor();
        var invalid = List.of(buy, reserve, rejected);

        // when
        var check = tutorialProgressService.check(lesson.id(), invalid);
        assertThatThrownBy(() -> tutorialProgressService.complete(7, lesson.id(), invalid))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(tutorialCompletionRepository, tutorialStepResultRepository);
        tutorialProgressService.complete(7, lesson.id(), List.of(buy, reserve, sell));

        // then
        assertThat(check.result()).isEqualTo(StepResult.REJECTED);
        verify(tutorialStepResultRepository).saveAll(eq(17L), steps.capture());
        assertThat(steps.getValue()).hasSize(3).filteredOn(step -> step.stepId().equals("sell"))
                .containsExactly(new StepFinalResult("sell", StepType.ACTION, "market-order", true, true, FinalResult.CORRECT));
    }

    private TutorialCompletion newCompletion(long id, String tutorialId) {
        var completion = new TutorialCompletion(7, tutorialId, 3, 0, now);
        ReflectionTestUtils.setField(completion, "id", id);
        return completion;
    }

    private Step orderStep(SandboxAction order) {
        var quantity = new IntRange(order.quantity(), order.quantity());
        var price = order.limitPrice() == null ? null : new IntRange(order.limitPrice(), order.limitPrice());
        var expected = new ExpectedAction(order.action(), order.symbol(), order.orderType(), quantity, price);
        return TutorContentFixtures.actionStep().id(order.stepId()).expected(List.of(expected)).solution(order).build();
    }

    private List<Attempt.Submission> answers(String target, String choice, int value) {
        return List.of(new Attempt.Submission("s1", new Answer(Type.SELECT, target, null, null, null)),
                new Attempt.Submission("s2", new Answer(Type.CHOICE, null, choice, null, null)),
                new Attempt.Submission("s3", new Answer(Type.NUMBER, null, null, BigDecimal.valueOf(value), "주")));
    }

    @Test
    @DisplayName("즉시 매수와 대기 매수의 제출과 다음 단계 진입 시점을 구분하고 재조회해도 중복 체결하지 않는다")
    void getStepPortfolio_replaysOnce_buyAtDifferentTicks() {
        // given
        Tutorial tutorial = PortfolioScenarios.single(1000000, 10000L, 10200L, 9900L);
        when(tutorContentCatalog.findTutorial(tutorial.id())).thenReturn(Optional.of(tutorial));
        var immediate = List.of(buy("s0", 5));
        var pending = List.of(new SandboxAction("s0", ActionType.BUY, "AAA", OrderType.LIMIT, 5, 9950L));

        // when
        var submitted = tutorialProgressService.check(tutorial.id(), immediate).portfolio();
        var reserved = tutorialProgressService.check(tutorial.id(), pending).portfolio();

        // then
        assertThat(submitted.totalMarketValue()).isEqualTo(50000);
        assertThat(reserved.totalPurchaseAmount()).isZero();
        for (int i = 0; i < 3; i++) {
            var first = tutorialProgressService.getStepPortfolio(tutorial.id(), "s1", immediate).portfolio();
            var second = tutorialProgressService.getStepPortfolio(tutorial.id(), "s1", pending).portfolio();
            assertThat(first.totalMarketValue()).isEqualTo(51000);
            assertThat(second.totalMarketValue()).isZero();
            assertThat(tutorialProgressService.check(tutorial.id(),
                    List.of(pending.get(0), hold("s1"), hold("s2"))).portfolio().totalPurchaseAmount()).isEqualTo(49500);
        }
    }

    @Test
    @DisplayName("즉시 매도와 대기 매도 모두 같은 이력을 세 번 재생해도 손익을 한 번만 반영한다")
    void check_realizesOnce_repeatedSellHistory() {
        // given
        var tutorial = PortfolioScenarios.single(10000, 10000L, 11000L, 12000L);
        when(tutorContentCatalog.findTutorial(tutorial.id())).thenReturn(Optional.of(tutorial));
        var immediate = new SandboxAction("s1", ActionType.SELL, "AAA", OrderType.MARKET, 1, null);
        var pending = new SandboxAction("s1", ActionType.SELL, "AAA", OrderType.LIMIT, 1, 12000L);

        for (int i = 0; i < 3; i++) {
            // when
            var sold = tutorialProgressService.check(tutorial.id(), List.of(buy("s0", 1), immediate)).portfolio();
            var filled = tutorialProgressService.getStepPortfolio(tutorial.id(), "s2",
                    List.of(buy("s0", 1), pending)).portfolio();

            // then
            assertThat(sold.realizedPnl()).isEqualTo(1000);
            assertThat(filled.realizedPnl()).isEqualTo(2000);
            assertThat(filled.holdings()).isEmpty();
            assertThat(filled.totalReturnRate()).isZero();
        }
    }

    @Test
    @DisplayName("진행 확인을 반복하거나 답변 순서가 틀리고 누락된 기록은 저장하지 않는다")
    void complete_skipsWrites_unfinishedAnswers() {
        // given
        var lesson = PracticeCatalog.load().findTutorial("t25").orElseThrow();
        when(tutorContentCatalog.findTutorial("t25")).thenReturn(Optional.of(lesson));
        var answers = answers("sell-price", "prior-bid", 0);
        var firstWrong = answers("sell-qty", "wrong-bid", 1).subList(0, 1);

        // when
        tutorialProgressService.check("t25", firstWrong);
        tutorialProgressService.check("t25", firstWrong);
        for (var invalid : List.of(firstWrong, answers.subList(0, 2), answers.subList(1, 3),
                List.of(answers.get(0), answers.get(2), answers.get(1)))) {
            assertThatThrownBy(() -> tutorialProgressService.complete(7, "t25", invalid))
                    .isInstanceOf(BusinessException.class);
        }

        // then
        verifyNoInteractions(tutorialCompletionRepository, tutorialStepResultRepository);
    }

    @Test
    @DisplayName("종료 결과가 누락되거나 수업의 실습 순서와 다르면 상세 저장 전에 중단한다")
    void complete_throws_inconsistentFinalSteps() {
        // given
        var lesson = stubTutorial();
        var service = spy(tutorialProgressService);
        var first = new StepFinalResult("s1", StepType.ACTION, "market-order", true, true, FinalResult.CORRECT);
        var second = new StepFinalResult("s2", StepType.ACTION, "market-order", true, true, FinalResult.CORRECT);
        when(tutorialCompletionRepository.save(any())).thenReturn(newCompletion(17L, lesson.id()));
        var actions = lesson.steps().stream().map(Step::solution).toList();

        // when
        for (var invalid : List.of(List.of(first), List.of(second, first))) {
            doReturn(new CompletionResult(17L, invalid)).when(service).completionResult(any(), any());
            assertThatThrownBy(() -> service.complete(7, lesson.id(), actions)).isInstanceOf(IllegalStateException.class);
        }

        // then
        verifyNoInteractions(tutorialStepResultRepository);
    }
}
