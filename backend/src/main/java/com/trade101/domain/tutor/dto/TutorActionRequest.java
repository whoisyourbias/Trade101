package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "단계별 시도. HOLD는 주문 필드 없이, BUY·SELL은 종목·주문 유형·양수 수량을 전달합니다. LIMIT만 양수 지정가가 필요합니다.")
public record TutorActionRequest(String stepId, ActionType action, String symbol, OrderType orderType,
        Integer quantity, Long limitPrice) {
    public SandboxAction toSandboxAction() {
        return new SandboxAction(stepId, action, symbol, orderType, quantity, limitPrice);
    }
}
