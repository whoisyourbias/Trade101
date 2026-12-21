package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.content.model.ActionType;

public record PendingOrderResponse(String symbol, ActionType action, int quantity, long limitPrice) {
}
