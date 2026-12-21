package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;

public record AppliedActionResponse(String stepId, ActionType action, String symbol, OrderType orderType,
        Integer quantity, Long limitPrice) {
}
