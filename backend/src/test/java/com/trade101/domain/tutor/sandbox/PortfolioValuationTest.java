package com.trade101.domain.tutor.sandbox;

import static com.trade101.domain.tutor.support.PortfolioScenarios.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PortfolioValuationTest {
    static PortfolioValuation evaluate(Tutorial tutorial, SandboxAction... orders) {
        TutorialSandbox sandbox = new TutorialSandbox();
        SandboxPortfolio portfolio = sandbox.replay(tutorial, List.of(orders)).portfolio();
        PortfolioValuation value = PortfolioValuation.evaluate(tutorial.scenario(), portfolio);
        assertThat(value.totalAssets().subtract(ExactAmount.of(tutorial.scenario().initialCash())))
                .isEqualTo(value.totalUnrealizedPnl().add(value.realizedPnl()));
        return value;
    }

    @Test
    @DisplayName("4-1 수량 가중 평균과 주식 평가액, 현금 포함 총자산을 구분한다")
    void evaluate_separatesAssets_twoPurchases() {
        // given
        Tutorial tutorial = single(400000, 10000L, 8000L, 9000L);
        evaluate(tutorial, buy(0, 10));
        evaluate(tutorial, buy(0, 10), buy(1, 30));

        // when
        PortfolioValuation value = evaluate(tutorial, buy(0, 10), buy(1, 30), hold(2));

        // then
        var item = value.holdings().get(0);
        assertThat(item.holding().quantity()).isEqualTo(40);
        assertThat(item.holding().averagePrice()).isEqualTo(ExactAmount.of(8500));
        assertThat(item.holding().purchaseAmount()).isEqualTo(ExactAmount.of(340000));
        assertThat(item.marketValue()).isEqualTo(ExactAmount.of(360000));
        assertThat(item.unrealizedPnl()).isEqualTo(ExactAmount.of(20000));
        assertThat(item.returnRate()).isEqualByComparingTo("5.88");
        assertThat(value.totalAssets()).isEqualTo(ExactAmount.of(420000));
    }

    @Test
    @DisplayName("대기 매수는 현금만 예약하고 이후 실제 체결가로 원가를 반영한다")
    void evaluate_usesFillPrice_pendingBuy() {
        // given
        Tutorial tutorial = single(20000, 10000L, 9000L);
        SandboxAction order = new SandboxAction("s0", ActionType.BUY, "AAA", OrderType.LIMIT, 2, 9500L);

        // when
        PortfolioValuation pending = evaluate(tutorial, order);
        PortfolioValuation filled = evaluate(tutorial, order, hold(1));

        // then
        assertThat(pending.holdings()).isEmpty();
        assertThat(pending.totalReturnRate()).isZero();
        assertThat(pending.totalAssets()).isEqualTo(ExactAmount.of(20000));
        assertThat(filled.totalPurchaseAmount()).isEqualTo(ExactAmount.of(18000));
    }

    @Test
    @DisplayName("평가 시점의 주가가 커져도 평가금액이 넘치지 않는다")
    void evaluate_preservesMarketValue_priceSurge() {
        // given
        Tutorial tutorial = single(2, 1L, Long.MAX_VALUE);

        // when
        PortfolioValuation result = evaluate(tutorial, buy(0, 2), hold(1));

        // then
        assertThat(result.totalMarketValue().won().toString()).isEqualTo("18446744073709551614");
    }
}
