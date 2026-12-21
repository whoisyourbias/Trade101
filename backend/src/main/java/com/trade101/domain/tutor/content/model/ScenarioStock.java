package com.trade101.domain.tutor.content.model;

import java.util.List;

public record ScenarioStock(String symbol, String name, List<Long> prices) {
    public ScenarioStock {
        prices = List.copyOf(prices);
    }
}
