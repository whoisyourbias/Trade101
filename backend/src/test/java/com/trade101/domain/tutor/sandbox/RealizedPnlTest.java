package com.trade101.domain.tutor.sandbox;

import static com.trade101.domain.tutor.sandbox.PortfolioValuationTest.evaluate;
import static com.trade101.domain.tutor.support.PortfolioScenarios.buy;
import static com.trade101.domain.tutor.support.PortfolioScenarios.sell;
import static com.trade101.domain.tutor.support.PortfolioScenarios.hold;
import static com.trade101.domain.tutor.support.PortfolioScenarios.single;
import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Tutorial;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RealizedPnlTest {
    @Test
    @DisplayName("4-2 가격이 하락해도 앞서 확정한 이익은 유지되고 재매수 시 원가만 새로 시작한다")
    void evaluate_preservesProfit_partialSaleAndReentry() {
        // given
        Tutorial lesson = single(100000, 10000L, 12000L, 9000L, 7000L);
        SandboxAction first = buy(0, 10);
        SandboxAction second = sell(1, 4);
        evaluate(lesson, first);

        // when
        var sold = evaluate(lesson, first, second);
        var down = evaluate(lesson, first, second, hold(2));
        var closed = evaluate(lesson, first, second, sell(2, 6));
        var reopened = evaluate(lesson, first, second, sell(2, 6), buy(3, 1));

        // then
        assertThat(sold.totalPurchaseAmount()).isEqualTo(ExactAmount.of(60000));
        assertThat(sold.holdings().get(0).holding().averagePrice()).isEqualTo(ExactAmount.of(10000));
        assertThat(sold.realizedPnl()).isEqualTo(ExactAmount.of(8000));
        assertThat(sold.totalUnrealizedPnl()).isEqualTo(ExactAmount.of(12000));
        assertThat(down.realizedPnl()).isEqualTo(sold.realizedPnl());
        assertThat(down.totalUnrealizedPnl()).isEqualTo(ExactAmount.of(-6000));
        assertThat(closed.holdings()).isEmpty();
        assertThat(closed.realizedPnl()).isEqualTo(ExactAmount.of(2000));
        assertThat(reopened.realizedPnl()).isEqualTo(closed.realizedPnl());
        assertThat(reopened.totalPurchaseAmount()).isEqualTo(ExactAmount.of(7000));
    }

    @Test
    @DisplayName("매도 예약 뒤 추가 매수한 경우 실제 체결 직전 원가로 손익을 구한다")
    void evaluate_usesUpdatedCost_pendingSale() {
        // given
        Tutorial lesson = single(40000, 10000L, 10000L, 8000L, 12000L, 10000L);
        SandboxAction reserve = new SandboxAction("s1", ActionType.SELL, "AAA", OrderType.LIMIT, 1, 11000L);

        // when
        var pending = evaluate(lesson, buy(0, 2), reserve, buy(2, 2));
        var filled = evaluate(lesson, buy(0, 2), reserve, buy(2, 2), hold(3), hold(4));

        // then
        assertThat(pending.totalMarketValue()).isEqualTo(ExactAmount.of(32000));
        assertThat(pending.realizedPnl()).isEqualTo(ExactAmount.ZERO);
        assertThat(filled.totalPurchaseAmount()).isEqualTo(ExactAmount.of(27000));
        assertThat(filled.realizedPnl()).isEqualTo(ExactAmount.of(3000));
        assertThat(filled.totalUnrealizedPnl()).isEqualTo(ExactAmount.of(3000));
    }

    @Test
    @DisplayName("나눠 팔아도 단수를 이월하고 표시할 때만 손익별로 반올림한다")
    void evaluate_roundsOnlyForDisplay_fractionalCost() {
        // given
        Tutorial lesson = single(50000, 10000L, 10010L, 10010L, 10010L, 10010L);
        SandboxAction a = buy(0, 1);
        SandboxAction b = buy(1, 2);
        evaluate(lesson, a);
        var bought = evaluate(lesson, a, b);

        // when
        var first = evaluate(lesson, a, b, sell(2, 1));
        var second = evaluate(lesson, a, b, sell(2, 1), sell(3, 1));
        var third = evaluate(lesson, a, b, sell(2, 1), sell(3, 1), sell(4, 1));
        evaluate(lesson, a, buy(1, 3));
        var half = evaluate(lesson, a, buy(1, 3), sell(2, 1));

        // then
        assertThat(bought.holdings().get(0).holding().averagePrice().won()).isEqualTo(10007);
        assertThat(first.realizedPnl().won()).isEqualTo(3);
        assertThat(second.realizedPnl().won()).isEqualTo(7);
        assertThat(third.realizedPnl().won()).isEqualTo(10);
        assertThat(half.realizedPnl().won()).isEqualTo(3);
        assertThat(half.totalUnrealizedPnl().won()).isEqualTo(8);
        assertThat(half.totalAssets().won()).isEqualTo(50010);
    }
}
