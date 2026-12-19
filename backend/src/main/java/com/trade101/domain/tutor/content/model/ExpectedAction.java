package com.trade101.domain.tutor.content.model;

public record ExpectedAction(
        ActionType action,
        String symbol,
        OrderType orderType,
        IntRange quantity,
        IntRange limitPrice) {
}
