package com.trade101.domain.tutor.support;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.ExpectedAction;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.ScenarioStock;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import java.util.List;
import java.util.stream.IntStream;

public final class PortfolioScenarios {
    private PortfolioScenarios() {
    }

    public static Tutorial single(long cash, Long... prices) {
        return tutorial(cash, new ScenarioStock("AAA", "가상전자", List.of(prices)));
    }

    public static Tutorial tutorial(long cash, ScenarioStock... stocks) {
        List<Step> steps = IntStream.range(0, stocks[0].prices().size())
                .mapToObj(tick -> TutorContentFixtures.actionStep().id("s" + tick).tick(tick)
                        .expected(List.of(new ExpectedAction(ActionType.BUY, null, null, null, null),
                                new ExpectedAction(ActionType.SELL, null, null, null, null),
                                new ExpectedAction(ActionType.HOLD, null, null, null, null))).build()).toList();
        return TutorContentFixtures.tutorial().scenario(new Scenario(cash, List.of(stocks))).steps(steps).build();
    }

    public static SandboxAction buy(int tick, int quantity) {
        return new SandboxAction("s" + tick, ActionType.BUY, "AAA", OrderType.MARKET, quantity, null);
    }

    public static SandboxAction sell(int tick, int quantity) {
        return new SandboxAction("s" + tick, ActionType.SELL, "AAA", OrderType.MARKET, quantity, null);
    }

    public static SandboxAction hold(int tick) {
        return new SandboxAction("s" + tick, ActionType.HOLD, null, null, null, null);
    }
}
