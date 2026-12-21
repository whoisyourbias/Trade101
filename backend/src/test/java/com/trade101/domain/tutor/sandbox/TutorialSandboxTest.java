package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.PracticeCatalog;
import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import com.trade101.domain.tutor.content.model.ExpectedAction;
import com.trade101.domain.tutor.content.model.IntRange;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.ScenarioStock;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.support.PortfolioScenarios;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class TutorialSandboxTest {
    private final TutorialSandbox tutorialSandbox = new TutorialSandbox();

    @Test
    @DisplayName("시장가 매수와 매도는 해당 단계 가격으로 즉시 체결된다")
    void replay_fillsMarketOrders_validActions() {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(buy("s1", 1), sell("s2", 1)));

        // then
        assertThat(result.outcomes()).extracting(StepOutcome::result).containsExactly(StepResult.CORRECT, StepResult.CORRECT);
        assertThat(result.portfolio()).isEqualTo(new SandboxPortfolio(3, 102_000, 0,
                List.of(), List.of(), ExactAmount.of(2_000)));
        assertThat(result.allPracticesFinished()).isTrue();
        assertThat(result.firstTryCorrectCount()).isEqualTo(2);
        assertThat(result.exhaustedCount()).isZero();
    }

    @Test
    @DisplayName("즉시 체결 가능한 지정가 주문은 지정가 대신 현재가로 매수하고 매도한다")
    void replay_fillsAtCurrentPrice_marketableLimitOrders() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 1), anyStep("s3", 3));

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(
                limit("s1", ActionType.BUY, 2, 12_000), limit("s2", ActionType.SELL, 1, 10_000)));

        // then
        assertThat(result.portfolio().cash()).isEqualTo(91_000);
        assertThat(result.portfolio().reservedCash()).isZero();
        assertThat(result.portfolio().holdings()).containsExactly(new Holding("AAA", 1, 0, ExactAmount.of(10000)));
        assertThat(result.portfolio().pendingOrders()).isEmpty();
    }

    @Test
    @DisplayName("건너뛴 tick도 순회하여 지정가 매수를 체결하고 예약 차액을 반환한다")
    void replay_fillsPendingBuyAtIntermediateTick_tickSkipped() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 3), anyStep("s3", 3));

        // when
        ReplayResult pending = tutorialSandbox.replay(tutorial, List.of(limit("s1", ActionType.BUY, 2, 9_500)));
        ReplayResult filled = tutorialSandbox.replay(tutorial, List.of(limit("s1", ActionType.BUY, 2, 9_500), hold("s2")));

        // then
        assertThat(pending.portfolio().cash()).isEqualTo(100_000);
        assertThat(pending.portfolio().reservedCash()).isEqualTo(19_000);
        assertThat(pending.portfolio().pendingOrders()).containsExactly(new PendingOrder("AAA", ActionType.BUY, 2, 9_500));
        assertThat(filled.portfolio().cash()).isEqualTo(82_000);
        assertThat(filled.portfolio().reservedCash()).isZero();
        assertThat(filled.portfolio().holdings()).containsExactly(new Holding("AAA", 2, 0, ExactAmount.of(18000)));
        assertThat(filled.portfolio().pendingOrders()).isEmpty();
    }

    @Test
    @DisplayName("미체결 매도는 수량을 예약하고 이후 tick 가격으로 체결된다")
    void replay_reservesAndFillsPendingSell_priceRises() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 0), anyStep("s3", 3), anyStep("s4", 3));
        List<SandboxAction> orders = List.of(buy("s1", 2), limit("s2", ActionType.SELL, 1, 10_500));

        // when
        ReplayResult pending = tutorialSandbox.replay(tutorial, orders);
        ReplayResult filled = tutorialSandbox.replay(tutorial, List.of(orders.get(0), orders.get(1), hold("s3")));

        // then
        assertThat(pending.portfolio().holdings()).containsExactly(new Holding("AAA", 2, 1, ExactAmount.of(20000)));
        assertThat(filled.portfolio().cash()).isEqualTo(91_000);
        assertThat(filled.portfolio().holdings()).containsExactly(new Holding("AAA", 1, 0, ExactAmount.of(10000)));
        assertThat(filled.portfolio().pendingOrders()).isEmpty();
    }

    @Test
    @DisplayName("미체결 주문은 접수 순서를 유지하며 종목별 가격으로 체결된다")
    void replay_preservesPendingOrderOrder_multipleStocks() {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().scenario(new Scenario(100_000, List.of(
                new ScenarioStock("AAA", "가상전자", List.of(10_000L, 9_000L)),
                new ScenarioStock("BBB", "가상은행", List.of(20_000L, 18_000L)))))
                .steps(List.of(anyStep("s1", 0), anyStep("s2", 0), anyStep("s3", 1), anyStep("s4", 1))).build();
        SandboxAction second = new SandboxAction("s2", ActionType.BUY, "BBB", OrderType.LIMIT, 1, 19_000L);

        // when
        ReplayResult pending = tutorialSandbox.replay(tutorial, List.of(limit("s1", ActionType.BUY, 1, 9_500), second));
        ReplayResult filled = tutorialSandbox.replay(tutorial, List.of(limit("s1", ActionType.BUY, 1, 9_500), second, hold("s3")));

        // then
        assertThat(pending.portfolio().pendingOrders()).extracting(PendingOrder::symbol).containsExactly("AAA", "BBB");
        assertThat(filled.portfolio().cash()).isEqualTo(73_000);
        assertThat(filled.portfolio().holdings()).containsExactly(new Holding("AAA", 1, 0, ExactAmount.of(9000)), new Holding("BBB", 1, 0, ExactAmount.of(18000)));
    }

    @Test
    @DisplayName("예약 현금을 제외한 가용 현금이 부족하면 오답 비교 전에 거절한다")
    void replay_rejectsBeforeExpectedComparison_cashReserved() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), TutorContentFixtures.actionStep().id("s2").build());
        List<SandboxAction> actions = List.of(limit("s1", ActionType.BUY, 10, 9_000), buy("s2", 2));

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, actions);

        // then
        StepOutcome outcome = result.outcomes().get(1);
        assertThat(outcome.result()).isEqualTo(StepResult.REJECTED);
        assertThat(outcome.rejectionReason()).isEqualTo(RejectionReason.INSUFFICIENT_CASH);
        assertThat(outcome.attempt()).isEqualTo(1);
        assertThat(outcome.appliedSolution()).isNull();
        assertThat(result.portfolio().cash()).isEqualTo(100_000);
        assertThat(result.portfolio().reservedCash()).isEqualTo(90_000);
        assertThat(result.allPracticesFinished()).isFalse();
    }

    @Test
    @DisplayName("예약 수량을 제외한 매도 가능 수량이 부족하면 거절한다")
    void replay_rejectsSell_quantityReserved() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 0), anyStep("s3", 0));

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(
                buy("s1", 2), limit("s2", ActionType.SELL, 2, 12_000), sell("s3", 1)));

        // then
        assertThat(result.outcomes().get(2).rejectionReason()).isEqualTo(RejectionReason.INSUFFICIENT_QUANTITY);
        assertThat(result.portfolio().holdings()).containsExactly(new Holding("AAA", 2, 2, ExactAmount.of(20000)));
        assertThat(result.portfolio().cash()).isEqualTo(80_000);
    }

    @Test
    @DisplayName("보유한 적 없는 종목의 매도는 수량 부족으로 거절한다")
    void replay_rejectsSell_stockNeverHeld() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0));

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(sell("s1", 1)));

        // then
        assertThat(result.outcomes().get(0).result()).isEqualTo(StepResult.REJECTED);
        assertThat(result.outcomes().get(0).rejectionReason()).isEqualTo(RejectionReason.INSUFFICIENT_QUANTITY);
        assertThat(result.portfolio().holdings()).isEmpty();
        assertThat(result.allPracticesFinished()).isFalse();
    }

    @Test
    @DisplayName("즉시 체결 지정가 매수도 지정가 금액 전액을 확보해야 접수한다")
    void replay_rejectsLimitBuy_limitReservationExceedsCash() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0));

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(limit("s1", ActionType.BUY, 10, 11_000)));

        // then
        assertThat(result.outcomes().get(0).rejectionReason()).isEqualTo(RejectionReason.INSUFFICIENT_CASH);
        assertThat(result.portfolio().cash()).isEqualTo(100_000);
    }

    @Test
    @DisplayName("첫 오답은 잔고를 바꾸지 않고 두 번째 정답은 행동을 적용한다")
    void replay_appliesOnlyCorrectAction_incorrectThenCorrect() {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();

        // when
        ReplayResult first = tutorialSandbox.replay(tutorial, List.of(buy("s1", 2)));
        ReplayResult second = tutorialSandbox.replay(tutorial, List.of(buy("s1", 2), buy("s1", 1)));

        // then
        assertThat(first.outcomes().get(0).result()).isEqualTo(StepResult.INCORRECT);
        assertThat(first.portfolio().cash()).isEqualTo(100_000);
        assertThat(first.portfolio().holdings()).isEmpty();
        assertThat(second.outcomes()).extracting(StepOutcome::result).containsExactly(StepResult.INCORRECT, StepResult.CORRECT);
        assertThat(second.outcomes().get(1).attempt()).isEqualTo(2);
        assertThat(second.firstTryCorrectCount()).isZero();
        assertThat(second.portfolio().cash()).isEqualTo(90_000);
    }

    @Test
    @DisplayName("두 번 틀리면 모범 행동을 적용하고 소진 수를 센다")
    void replay_appliesSolution_twoIncorrectAttempts() {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(hold("s1"), hold("s1"), sell("s2", 1)));

        // then
        assertThat(result.outcomes()).extracting(StepOutcome::result)
                .containsExactly(StepResult.INCORRECT, StepResult.EXHAUSTED, StepResult.CORRECT);
        assertThat(result.outcomes().get(1).appliedSolution()).isEqualTo(buy("s1", 1));
        assertThat(result.exhaustedCount()).isEqualTo(1);
        assertThat(result.firstTryCorrectCount()).isEqualTo(1);
        assertThat(result.allPracticesFinished()).isTrue();
        assertThat(result.portfolio().cash()).isEqualTo(102_000);
    }

    @Test
    @DisplayName("첫 오답 뒤 잔고 부족은 두 번째 시도 위치를 유지하며 거절한다")
    void replay_preservesAttemptNumber_rejectedAfterIncorrect() {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(hold("s1"), buy("s1", 11)));

        // then
        assertThat(result.outcomes().get(1).result()).isEqualTo(StepResult.REJECTED);
        assertThat(result.outcomes().get(1).attempt()).isEqualTo(2);
        assertThat(result.exhaustedCount()).isZero();
        assertThat(result.portfolio().cash()).isEqualTo(100_000);
    }

    @Test
    @DisplayName("기대 행동은 명시한 필드와 양 끝을 포함한 범위만 검사하며 대안을 허용한다")
    void replay_matchesAnyExpectedAction_inclusiveRangesAndOptionalFields() {
        // given
        Step step = TutorContentFixtures.actionStep().expected(List.of(
                new ExpectedAction(ActionType.HOLD, null, null, null, null),
                new ExpectedAction(ActionType.BUY, null, OrderType.LIMIT, new IntRange(1, 2), new IntRange(9_000, 10_000))))
                .build();
        Tutorial tutorial = withSteps(step, anyStep("s2", 0));

        // when
        ReplayResult lower = tutorialSandbox.replay(tutorial, List.of(limit("s1", ActionType.BUY, 1, 9_000)));
        ReplayResult upper = tutorialSandbox.replay(tutorial, List.of(limit("s1", ActionType.BUY, 2, 10_000)));
        ReplayResult alternative = tutorialSandbox.replay(tutorial, List.of(hold("s1")));

        // then
        assertThat(lower.outcomes().get(0).result()).isEqualTo(StepResult.CORRECT);
        assertThat(upper.outcomes().get(0).result()).isEqualTo(StepResult.CORRECT);
        assertThat(alternative.outcomes().get(0).result()).isEqualTo(StepResult.CORRECT);
    }

    @Test
    @DisplayName("INFO는 기록하지 않고 현재 시도 단계까지만 시간을 진행한다")
    void replay_skipsInfoAndStopsAtRequestedStep_partialLog() {
        // given
        Step info = TutorContentFixtures.actionStep().id("info").type(StepType.INFO).tick(2)
                .allowedActions(null).expected(null).solution(null).feedback(null).build();
        Tutorial tutorial = withSteps(anyStep("s1", 0), info, anyStep("s2", 3));

        // when
        ReplayResult partial = tutorialSandbox.replay(tutorial, List.of(hold("s1")));
        ReplayResult complete = tutorialSandbox.replay(tutorial, List.of(hold("s1"), hold("s2")));

        // then
        assertThat(partial.portfolio().tick()).isZero();
        assertThat(partial.allPracticesFinished()).isFalse();
        assertThat(complete.portfolio().tick()).isEqualTo(3);
        assertThat(complete.allPracticesFinished()).isTrue();
    }

    @Test
    @DisplayName("모든 실습 단계가 끝나도 미체결 주문과 예약을 그대로 둔다")
    void replay_keepsPendingOrders_allPracticesFinished() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 0), anyStep("s3", 0));

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(
                buy("s1", 2), limit("s2", ActionType.SELL, 1, 12_000), limit("s3", ActionType.BUY, 1, 9_000)));

        // then
        assertThat(result.allPracticesFinished()).isTrue();
        assertThat(result.portfolio().pendingOrders()).containsExactly(
                new PendingOrder("AAA", ActionType.SELL, 1, 12_000), new PendingOrder("AAA", ActionType.BUY, 1, 9_000));
        assertThat(result.portfolio().reservedCash()).isEqualTo(9_000);
        assertThat(result.portfolio().cash()).isEqualTo(80_000);
        assertThat(result.portfolio().holdings()).containsExactly(new Holding("AAA", 2, 1, ExactAmount.of(20000)));
    }

    @Test
    @DisplayName("같은 기록은 반복 호출과 다른 기록 실행 뒤에도 동일한 불변 결과를 낸다")
    void replay_returnsSameImmutableResult_repeatedCalls() {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();
        List<SandboxAction> actions = List.of(buy("s1", 1));

        // when
        ReplayResult first = tutorialSandbox.replay(tutorial, actions);
        tutorialSandbox.replay(tutorial, List.of(hold("s1"), hold("s1")));
        ReplayResult second = tutorialSandbox.replay(tutorial, actions);

        // then
        assertThat(second).isEqualTo(first);
        assertThatThrownBy(() -> first.outcomes().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> first.portfolio().holdings().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> first.portfolio().pendingOrders().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @MethodSource("invalidFieldActions")
    @DisplayName("행동별 필수·금지 필드와 종목·양수 조건을 어기면 기록 위반이다")
    void replay_rejectsInvalidFields_malformedAction(SandboxAction action) {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();

        // when
        // then
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial, Arrays.asList(action)))
                .isInstanceOf(ActionLogViolation.class).hasMessageContaining("행동");
    }

    @ParameterizedTest
    @MethodSource("invalidLogs")
    @DisplayName("빈 기록·단계 순서·끝난 단계 재시도·길이 초과·중간 거절은 기록 위반이다")
    void replay_rejectsInvalidLog_invalidProgress(List<SandboxAction> actions) {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();

        // when
        // then
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial, actions)).isInstanceOf(ActionLogViolation.class)
                .hasMessageNotContaining("null");
    }

    @Test
    @DisplayName("허용 행동 밖의 주문은 정답 여부와 무관하게 기록 위반이다")
    void replay_rejectsDisallowedAction_actionNotAllowed() {
        // given
        Tutorial tutorial = withSteps(TutorContentFixtures.actionStep().allowedActions(Set.of(ActionType.BUY)).build());

        // when
        // then
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial, List.of(hold("s1"))))
                .isInstanceOf(ActionLogViolation.class).hasMessageContaining("허용");
    }

    @Test
    @DisplayName("잔고가 있어도 종목·주문 유형·수량·지정가가 기대 조건을 벗어나면 오답이다")
    void replay_rejectsExpectedMismatch_executableOrders() {
        // given
        Step step = TutorContentFixtures.actionStep().expected(List.of(new ExpectedAction(
                ActionType.BUY, "AAA", OrderType.LIMIT, new IntRange(2, 3), new IntRange(9_000, 10_000)))).build();
        Tutorial tutorial = TutorContentFixtures.tutorial().scenario(new Scenario(100_000, List.of(
                new ScenarioStock("AAA", "가상전자", List.of(10_000L)),
                new ScenarioStock("BBB", "가상은행", List.of(10_000L)))))
                .steps(List.of(step)).build();
        List<SandboxAction> actions = List.of(buy("s1", 2), limit("s1", ActionType.BUY, 1, 9_000),
                limit("s1", ActionType.BUY, 4, 9_000), limit("s1", ActionType.BUY, 2, 8_999),
                limit("s1", ActionType.BUY, 2, 10_001),
                new SandboxAction("s1", ActionType.BUY, "BBB", OrderType.LIMIT, 2, 9_000L));

        // when
        List<ReplayResult> results = actions.stream().map(action -> tutorialSandbox.replay(tutorial, List.of(action))).toList();

        // then
        assertThat(results).allSatisfy(result -> {
            assertThat(result.outcomes().get(0).result()).isEqualTo(StepResult.INCORRECT);
            assertThat(result.portfolio().cash()).isEqualTo(100_000);
            assertThat(result.portfolio().pendingOrders()).isEmpty();
        });
    }

    @Test
    @DisplayName("INFO 단계는 행동 기록에 포함할 수 없다")
    void replay_rejectsInfoAction_infoRecorded() {
        // given
        Step info = TutorContentFixtures.actionStep().id("info").type(StepType.INFO)
                .allowedActions(null).expected(null).solution(null).feedback(null).build();
        Tutorial tutorial = withSteps(info, anyStep("s1", 0));

        // when
        // then
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial, List.of(hold("info"))))
                .isInstanceOf(ActionLogViolation.class).hasMessageContaining("순서");
    }

    @Test
    @DisplayName("가용 현금과 수량을 정확히 모두 쓰는 주문도 체결할 수 있다")
    void replay_acceptsExactBalance_ordersUseAllAvailableResources() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 0));

        // when
        ReplayResult result = tutorialSandbox.replay(tutorial, List.of(buy("s1", 10), sell("s2", 10)));

        // then
        assertThat(result.outcomes()).extracting(StepOutcome::result).containsExactly(StepResult.CORRECT, StepResult.CORRECT);
        assertThat(result.portfolio().cash()).isEqualTo(100_000);
        assertThat(result.portfolio().holdings()).isEmpty();
        assertThat(result.portfolio().realizedPnl()).isEqualTo(ExactAmount.ZERO);
    }

    @Test
    @DisplayName("가격과 수량의 곱이 long 범위를 넘으면 잘못된 기록으로 거절한다")
    void replay_rejectsOverflow_orderAmountTooLarge() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0));

        // when
        // then
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial,
                List.of(limit("s1", ActionType.BUY, 2, Long.MAX_VALUE))))
                .isInstanceOf(ActionLogViolation.class);
    }

    @Test
    @DisplayName("단계 진입은 중간 안내 단계를 지나며 지정가 매수를 체결하고 예약 차액을 반환한다")
    void portfolioAt_fillsPendingBuy_intermediateTickCrossesLimit() {
        // given
        Step target = infoStep("target", 3);
        Tutorial tutorial = withSteps(anyStep("s1", 0), infoStep("info", 1), target);
        List<SandboxAction> actions = List.of(limit("s1", ActionType.BUY, 2, 9_500));

        // when
        SandboxPortfolio portfolio = tutorialSandbox.portfolioAt(tutorial, actions, target);

        // then
        assertThat(portfolio).isEqualTo(new SandboxPortfolio(3, 82_000, 0,
                List.of(new Holding("AAA", 2, 0, ExactAmount.of(18000))), List.of(), ExactAmount.ZERO));
        assertThat(tutorialSandbox.portfolioAt(tutorial, actions, target)).isEqualTo(portfolio);
    }

    @Test
    @DisplayName("대상 ACTION 단계 tick의 체결도 해당 단계의 행동 없이 반영한다")
    void portfolioAt_fillsPendingBuy_targetActionTickCrossesLimit() {
        // given
        Step target = anyStep("s2", 2);
        Tutorial tutorial = withSteps(anyStep("s1", 0), target);

        // when
        SandboxPortfolio portfolio = tutorialSandbox.portfolioAt(tutorial,
                List.of(limit("s1", ActionType.BUY, 1, 9_500)), target);

        // then
        assertThat(portfolio.tick()).isEqualTo(2);
        assertThat(portfolio.cash()).isEqualTo(91_000);
        assertThat(portfolio.reservedCash()).isZero();
        assertThat(portfolio.holdings()).containsExactly(new Holding("AAA", 1, 0, ExactAmount.of(9000)));
    }

    @Test
    @DisplayName("앞에 실습 단계가 없으면 빈 기록으로 안내와 첫 실습 단계에 진입한다")
    void portfolioAt_allowsEmptyLog_noPriorActionSteps() {
        // given
        Step info = infoStep("info", 1);
        Step firstAction = anyStep("s1", 2);
        Tutorial tutorial = withSteps(info, firstAction);

        // when
        SandboxPortfolio infoPortfolio = tutorialSandbox.portfolioAt(tutorial, List.of(), info);
        SandboxPortfolio actionPortfolio = tutorialSandbox.portfolioAt(tutorial, List.of(), firstAction);

        // then
        assertThat(infoPortfolio).isEqualTo(new SandboxPortfolio(1, 100_000, 0, List.of(), List.of(), ExactAmount.ZERO));
        assertThat(actionPortfolio).isEqualTo(new SandboxPortfolio(2, 100_000, 0, List.of(), List.of(), ExactAmount.ZERO));
    }

    @Test
    @DisplayName("모든 실습 뒤의 안내 단계에 진입해도 미체결 매수·매도와 예약을 유지한다")
    void portfolioAt_keepsPendingOrders_infoAfterAllActionSteps() {
        // given
        Step target = infoStep("target", 1);
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 0), anyStep("s3", 0), target);

        // when
        SandboxPortfolio portfolio = tutorialSandbox.portfolioAt(tutorial, List.of(buy("s1", 2),
                limit("s2", ActionType.SELL, 1, 13_000), limit("s3", ActionType.BUY, 1, 8_000)), target);

        // then
        assertThat(portfolio).isEqualTo(new SandboxPortfolio(1, 80_000, 8_000,
                List.of(new Holding("AAA", 2, 1, ExactAmount.of(20000))), List.of(new PendingOrder("AAA", ActionType.SELL, 1, 13_000),
                new PendingOrder("AAA", ActionType.BUY, 1, 8_000)), ExactAmount.ZERO));
    }

    @Test
    @DisplayName("이전 단계의 재시도 정답과 기회 소진은 모두 완료한 기록으로 받아들인다")
    void portfolioAt_acceptsFinishedSteps_retryOrSolutionApplied() {
        // given
        Step target = infoStep("target", 1);
        Tutorial tutorial = withSteps(TutorContentFixtures.actionStep().build(), target);

        // when
        SandboxPortfolio retried = tutorialSandbox.portfolioAt(tutorial, List.of(hold("s1"), buy("s1", 1)), target);
        SandboxPortfolio exhausted = tutorialSandbox.portfolioAt(tutorial, List.of(hold("s1"), hold("s1")), target);

        // then
        assertThat(retried).isEqualTo(exhausted);
        assertThat(exhausted.cash()).isEqualTo(90_000);
        assertThat(exhausted.holdings()).containsExactly(new Holding("AAA", 1, 0, ExactAmount.of(10000)));
    }

    @ParameterizedTest
    @MethodSource("invalidPortfolioLogs")
    @DisplayName("이전 단계 미완료·대상 이후 시도·잔고 부족·과도한 길이는 단계 진입 기록 위반이다")
    void portfolioAt_rejectsLog_invalidProgress(List<SandboxAction> actions) {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();
        Step target = tutorial.steps().get(1);

        // when
        // then
        assertThatThrownBy(() -> tutorialSandbox.portfolioAt(tutorial, actions, target))
                .isInstanceOf(ActionLogViolation.class);
    }

    @ParameterizedTest
    @MethodSource("invalidFieldActions")
    @DisplayName("단계 진입도 체크포인트와 같은 행동 필드 규칙을 적용한다")
    void portfolioAt_rejectsAction_invalidFields(SandboxAction action) {
        // given
        Tutorial tutorial = TutorContentFixtures.tutorial().build();

        // when
        // then
        assertThatThrownBy(() -> tutorialSandbox.portfolioAt(tutorial, Arrays.asList(action), tutorial.steps().get(1)))
                .isInstanceOf(ActionLogViolation.class);
    }

    private static Stream<List<SandboxAction>> invalidPortfolioLogs() {
        return Stream.of(null, List.of(), List.of(hold("s1")), List.of(buy("s1", 11)), List.of(sell("s1", 1)),
                List.of(buy("s1", 1), sell("s2", 1)), List.of(buy("s1", 1), hold("later")),
                List.of(hold("s1"), hold("s1"), hold("s1")), List.of(buy("s2", 1)));
    }

    private static Step infoStep(String id, int tick) {
        return TutorContentFixtures.actionStep().id(id).tick(tick).type(StepType.INFO)
                .allowedActions(null).expected(null).solution(null).feedback(null).build();
    }

    private static Stream<SandboxAction> invalidFieldActions() {
        List<SandboxAction> actions = new ArrayList<>();
        actions.add(null);
        actions.add(new SandboxAction(null, ActionType.HOLD, null, null, null, null));
        actions.add(new SandboxAction("s1", null, null, null, null, null));
        actions.add(new SandboxAction("s1", ActionType.HOLD, "AAA", null, null, null));
        actions.add(new SandboxAction("s1", ActionType.HOLD, null, OrderType.MARKET, null, null));
        actions.add(new SandboxAction("s1", ActionType.HOLD, null, null, 1, null));
        actions.add(new SandboxAction("s1", ActionType.HOLD, null, null, null, 1L));
        for (ActionType action : List.of(ActionType.BUY, ActionType.SELL)) {
            actions.add(new SandboxAction("s1", action, null, OrderType.MARKET, 1, null));
            actions.add(new SandboxAction("s1", action, "UNKNOWN", OrderType.MARKET, 1, null));
            actions.add(new SandboxAction("s1", action, "AAA", null, 1, null));
            actions.add(new SandboxAction("s1", action, "AAA", OrderType.MARKET, null, null));
            actions.add(new SandboxAction("s1", action, "AAA", OrderType.MARKET, 0, null));
            actions.add(new SandboxAction("s1", action, "AAA", OrderType.MARKET, -1, null));
            actions.add(new SandboxAction("s1", action, "AAA", OrderType.MARKET, 1, 1L));
            actions.add(new SandboxAction("s1", action, "AAA", OrderType.LIMIT, 1, null));
            actions.add(new SandboxAction("s1", action, "AAA", OrderType.LIMIT, 1, 0L));
            actions.add(new SandboxAction("s1", action, "AAA", OrderType.LIMIT, 1, -1L));
        }
        return actions.stream();
    }

    private static Stream<List<SandboxAction>> invalidLogs() {
        return Stream.of(null, List.of(), List.of(hold("s2")), List.of(hold("unknown")), List.of(hold("s1"), hold("s2")),
                List.of(buy("s1", 1), buy("s1", 1)), List.of(hold("s1"), hold("s1"), hold("s1")),
                List.of(buy("s1", 1), sell("s2", 1), sell("s2", 1)),
                List.of(hold("s1"), hold("s1"), hold("s2"), hold("s2"), hold("s2")),
                List.of(buy("s1", 11), buy("s1", 1)));
    }

    @Test
    @DisplayName("같은 대기 매수 두 건을 각각 체결하고 새 회차에는 원가를 넘기지 않는다")
    void replay_fillsBothOrders_identicalPendingBuys() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 0), anyStep("s3", 2));

        // when
        SandboxPortfolio filled = tutorialSandbox.replay(tutorial, List.of(limit("s1", ActionType.BUY, 1, 9500),
                limit("s2", ActionType.BUY, 1, 9500), hold("s3"))).portfolio();
        SandboxPortfolio next = tutorialSandbox.portfolioAt(tutorial, List.of(), tutorial.steps().get(0));

        // then
        assertThat(filled.holdings()).containsExactly(new Holding("AAA", 2, 0, ExactAmount.of(18000)));
        assertThat(filled.pendingOrders()).isEmpty();
        assertThat(next.holdings()).isEmpty();
        assertThat(next.realizedPnl()).isEqualTo(ExactAmount.ZERO);
    }

    @Test
    @DisplayName("보유 수량 또는 매도 후 현금이 범위를 초과하면 기록을 거절한다")
    void replay_rejectsOverflow_quantityOrCash() {
        // given
        Tutorial tutorial = PortfolioScenarios.single(Long.MAX_VALUE, 1L, 2L);

        // when
        // then
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial, List.of(buy("s0", Integer.MAX_VALUE), buy("s1", 1))))
                .isInstanceOf(ActionLogViolation.class).hasMessageContaining("보유 수량");
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial, List.of(buy("s0", 1), sell("s1", 1))))
                .isInstanceOf(ActionLogViolation.class).hasMessageContaining("현금");
    }

    private static Tutorial withSteps(Step... steps) {
        return TutorContentFixtures.tutorial().steps(List.of(steps)).build();
    }

    private static Step anyStep(String id, int tick) {
        return TutorContentFixtures.actionStep().id(id).tick(tick).expected(List.of(
                new ExpectedAction(ActionType.BUY, null, null, null, null),
                new ExpectedAction(ActionType.SELL, null, null, null, null),
                new ExpectedAction(ActionType.HOLD, null, null, null, null))).build();
    }

    private static SandboxAction buy(String stepId, int quantity) {
        return new SandboxAction(stepId, ActionType.BUY, "AAA", OrderType.MARKET, quantity, null);
    }

    private static SandboxAction sell(String stepId, int quantity) {
        return new SandboxAction(stepId, ActionType.SELL, "AAA", OrderType.MARKET, quantity, null);
    }

    private static SandboxAction limit(String stepId, ActionType action, int quantity, long price) {
        return new SandboxAction(stepId, action, "AAA", OrderType.LIMIT, quantity, price);
    }

    private static SandboxAction hold(String stepId) {
        return new SandboxAction(stepId, ActionType.HOLD, null, null, null, null);
    }

    @Test
    @DisplayName("빈 기록은 최초 진입에만 허용하고 실습당 두 번을 초과할 수 없다")
    void replay_limitsHistory_singlePractice() {
        // given
        var step = TutorContentFixtures.actionStep().build();
        var tutorial = TutorContentFixtures.tutorial().steps(List.of(step)).build();

        // when
        var initial = tutorialSandbox.portfolioAt(tutorial, List.of(), step);

        // then
        assertThat(initial.cash()).isEqualTo(tutorial.scenario().initialCash());
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial, List.of())).isInstanceOf(ActionLogViolation.class);
        assertThatThrownBy(() -> tutorialSandbox.replay(tutorial,
                List.of(step.solution(), step.solution(), step.solution()))).isInstanceOf(ActionLogViolation.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 5})
    @DisplayName("진입 시 한 번 체결한 수량으로 재시도하며 수량 칸과 체결 이유는 같다")
    void replay_usesEntryBalance_differentOrderSizes(int quantity) {
        // given
        var lesson = PracticeCatalog.load().findTutorial("live").orElseThrow();
        var order = new SandboxAction("a", ActionType.BUY, "AAA", OrderType.LIMIT, quantity, 9500L);
        var wrong = new Attempt.Submission("e", new Answer(Type.NUMBER, null, null, BigDecimal.ZERO, "주"));
        var right = new Attempt.Submission("e", new Answer(Type.NUMBER, null, null, BigDecimal.valueOf(quantity), "주"));
        var select = new Attempt.Submission("f", new Answer(Type.SELECT, "quantity", null, null, null));
        var reason = new Attempt.Submission("g", new Answer(Type.CHOICE, null, "filled", null, null));

        // when
        var entry = tutorialSandbox.portfolioAt(lesson, List.of(order), lesson.steps().get(1));
        var first = tutorialSandbox.replay(lesson, List.of(order, right, select, reason));
        var retry = tutorialSandbox.replay(lesson, List.of(order, wrong, right, select, reason));
        var exhausted = tutorialSandbox.replay(lesson, List.of(order, wrong, wrong));

        // then
        assertThat(entry.cash()).isEqualTo(100000 - 9000 * quantity);
        assertThat(entry.pendingOrders()).isEmpty();
        assertThat(first.firstTryCorrectCount()).isEqualTo(4);
        assertThat(retry.firstTryCorrectCount()).isEqualTo(3);
        assertThat(retry.allPracticesFinished()).isTrue();
        assertThat(exhausted.outcomes().get(2).revealedAnswer()).isEqualTo(right.answer());
        assertThat(List.of(first.portfolio(), retry.portfolio(), exhausted.portfolio())).containsOnly(entry);
    }

    @Test
    @DisplayName("매도 예약 6주를 제외하고 거절된 5주 대신 4주를 팔면 첫 시도에 성공한다")
    void replay_excludesRejectedOrder_sellReservedShares() {
        // given
        Tutorial tutorial = withSteps(anyStep("s1", 0), anyStep("s2", 0), anyStep("s3", 0));
        var buy = buy("s1", 10);
        var reserve = limit("s2", ActionType.SELL, 6, 12000);

        // when
        var rejected = tutorialSandbox.replay(tutorial, List.of(buy, reserve, sell("s3", 5)));
        var sold = tutorialSandbox.replay(tutorial, List.of(buy, reserve, sell("s3", 4)));

        // then
        assertThat(rejected.outcomes().get(2).result()).isEqualTo(StepResult.REJECTED);
        assertThat(sold.steps().get(2).firstTryCorrect()).isTrue();
        assertThat(sold.portfolio().holdings()).containsExactly(new Holding("AAA", 6, 6, ExactAmount.of(60000)));
    }

    @Test
    @DisplayName("혼합 수업의 두 답변은 재시도와 소진 후에도 주문과 대기 잔고를 유지한다")
    void replay_preservesPendingBuy_mixedAnswerPaths() {
        // given
        var lesson = PracticeCatalog.load().findTutorial("t31").orElseThrow();
        var first = lesson.steps().get(0).solution();
        var second = lesson.steps().get(2).solution();
        var reserved = new Attempt.Submission("b", new Answer(Type.CHOICE, null, "cash-reserved", null, null));
        var released = new Attempt.Submission("d", new Answer(Type.CHOICE, null, "released-in-example", null, null));
        var wrongReason = new Answer(Type.CHOICE, null, "filled", null, null);
        var wrongReservation = new Attempt.Submission("b", wrongReason);
        var wrongRelease = new Attempt.Submission("d", wrongReason);

        // when
        var correct = tutorialSandbox.replay(lesson, List.of(first, reserved, second, released));
        var retried = tutorialSandbox.replay(lesson, List.of(first, wrongReservation, reserved,
                second, wrongRelease, released));
        var exhausted = tutorialSandbox.replay(lesson, List.of(first, wrongReservation, wrongReservation,
                second, wrongRelease, wrongRelease));

        // then
        assertThat(correct.steps()).extracting(StepFinalResult::guided).containsExactly(true, false, true, false);
        assertThat(retried.firstTryCorrectCount()).isEqualTo(2);
        assertThat(exhausted.exhaustedCount()).isEqualTo(2);
        assertThat(exhausted.portfolio()).isEqualTo(retried.portfolio()).isEqualTo(correct.portfolio());
        assertThat(correct.portfolio().cash() - correct.portfolio().reservedCash()).isEqualTo(2000);
        assertThat(correct.portfolio().holdings()).containsExactly(new Holding("AAA", 6, 0, ExactAmount.of(60000)));
        assertThat(correct.portfolio().pendingOrders()).containsExactly(new PendingOrder("AAA", ActionType.BUY, 4, 9500));
    }
}
