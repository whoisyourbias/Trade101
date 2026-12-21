package com.trade101.domain.tutor.sandbox;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;

public record SandboxAction(
        String stepId,
        ActionType action,
        String symbol,
        OrderType orderType,
        Integer quantity,
        Long limitPrice) implements Attempt {
}
