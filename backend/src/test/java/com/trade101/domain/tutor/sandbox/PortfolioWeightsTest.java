package com.trade101.domain.tutor.sandbox;

import static com.trade101.domain.tutor.sandbox.PortfolioValuationTest.evaluate;
import static com.trade101.domain.tutor.support.PortfolioScenarios.buy;
import static com.trade101.domain.tutor.support.PortfolioScenarios.tutorial;
import static com.trade101.domain.tutor.support.PortfolioScenarios.hold;
import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.content.model.ScenarioStock;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PortfolioWeightsTest {
    @Test
    @DisplayName("4-4 전체 수익률은 남은 원가 기준이며 한 종목을 모두 팔아도 나머지 종목을 유지한다")
    void evaluate_excludesCash_twoStocks() {
        // given
        Tutorial lesson = tutorial(500000,
                new ScenarioStock("AAA", "가상전자", List.of(10000L, 10000L, 8000L, 8000L, 8000L)),
                new ScenarioStock("BBB", "가상식품", List.of(5000L, 5000L, 6000L, 6000L, 6000L)));
        SandboxAction first = buy(0, 30);
        SandboxAction second = new SandboxAction("s1", ActionType.BUY, "BBB", OrderType.MARKET, 20, null);
        SandboxAction sale = new SandboxAction("s3", ActionType.SELL, "BBB", OrderType.MARKET, 10, null);
        SandboxAction rest = new SandboxAction("s4", ActionType.SELL, "BBB", OrderType.MARKET, 10, null);
        evaluate(lesson, first);

        // when
        var start = evaluate(lesson, first, second);
        var changed = evaluate(lesson, first, second, hold(2));
        var partial = evaluate(lesson, first, second, hold(2), sale);
        var last = evaluate(lesson, first, second, hold(2), sale, rest);

        // then
        assertThat(start.holdings().get(0).weight(start.totalMarketValue())).isEqualByComparingTo("75");
        assertThat(start.holdings().get(1).weight(start.totalMarketValue())).isEqualByComparingTo("25");
        assertThat(changed.holdings().get(0).returnRate()).isEqualByComparingTo("-20");
        assertThat(changed.holdings().get(1).returnRate()).isEqualByComparingTo("20");
        assertThat(changed.holdings().get(0).unrealizedPnl()).isEqualTo(ExactAmount.of(-60000));
        assertThat(changed.holdings().get(1).unrealizedPnl()).isEqualTo(ExactAmount.of(20000));
        assertThat(changed.totalMarketValue().won()).isEqualTo(360000);
        assertThat(changed.totalUnrealizedPnl().won()).isEqualTo(-40000);
        assertThat(changed.totalReturnRate()).isEqualByComparingTo("-10");
        assertThat(partial.totalMarketValue()).isEqualTo(ExactAmount.of(300000));
        assertThat(partial.realizedPnl().won()).isEqualTo(10000);
        assertThat(partial.totalUnrealizedPnl().won()).isEqualTo(-50000);
        assertThat(partial.totalReturnRate()).isEqualByComparingTo("-14.29");
        assertThat(partial.portfolio().cash()).isEqualTo(160000);
        assertThat(partial.holdings().get(0).weight(partial.totalMarketValue())).isEqualByComparingTo("80");
        assertThat(last.holdings()).hasSize(1);
        assertThat(last.totalMarketValue().won()).isEqualTo(240000);
        assertThat(last.realizedPnl().won()).isEqualTo(20000);
        assertThat(last.holdings().get(0).weight(last.totalMarketValue())).isEqualByComparingTo("100");
    }

    @Test
    @DisplayName("세 종목의 비중이 같으면 각각 33.33%를 표시한다")
    void evaluate_roundsIndependently_threeEqualPositions() {
        // given
        List<Long> prices = List.of(1L, 1L, 1L);
        Tutorial lesson = tutorial(10, new ScenarioStock("AAA", "가", prices), new ScenarioStock("BBB", "나", prices),
                new ScenarioStock("CCC", "다", prices));

        // when
        var value = evaluate(lesson, buy(0, 1), new SandboxAction("s1", ActionType.BUY, "BBB", OrderType.MARKET, 1, null),
                new SandboxAction("s2", ActionType.BUY, "CCC", OrderType.MARKET, 1, null));

        // then
        assertThat(value.holdings()).hasSize(3).allSatisfy(item ->
                assertThat(item.weight(value.totalMarketValue())).isEqualByComparingTo("33.33"));
    }
}
