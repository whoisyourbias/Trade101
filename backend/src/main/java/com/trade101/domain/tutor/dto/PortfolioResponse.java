package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record PortfolioResponse(
        int tick,
        @Schema(description = "예약 현금을 포함한 보유 현금(원). 가용 현금은 cash - reservedCash입니다.") long cash,
        long reservedCash, List<HoldingResponse> holdings, List<PendingOrderResponse> pendingOrders) {
    public PortfolioResponse {
        holdings = List.copyOf(holdings);
        pendingOrders = List.copyOf(pendingOrders);
    }
}
