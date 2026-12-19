package com.trade101.domain.tutor.content.model;

import java.util.List;

public record Scenario(long initialCash, List<ScenarioStock> stocks) {
    public Scenario {
        stocks = List.copyOf(stocks);
    }
}
