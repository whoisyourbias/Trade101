package com.trade101.domain.tutor.sandbox;

import com.trade101.domain.tutor.content.model.ActionType;

public record PendingOrder(String symbol, ActionType action, int quantity, long limitPrice) {
}
