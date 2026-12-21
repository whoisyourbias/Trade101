package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;

public record PortfolioResponse(
        int tick,
        @Schema(description = "예약 현금을 포함한 보유 현금(원). 가용 현금은 cash - reservedCash입니다.") long cash,
        long reservedCash, List<HoldingResponse> holdings, List<PendingOrderResponse> pendingOrders,
        @Schema(description = "총매입금액(원)") BigInteger totalPurchaseAmount,
        @Schema(description = "현금 제외 총평가금액(원)") BigInteger totalMarketValue,
        @Schema(description = "보유 주식 총평가손익(원)") BigInteger totalUnrealizedPnl,
        @Schema(description = "총매입금액 기준 총수익률(%). 미보유 시 0") BigDecimal totalReturnRate,
        @Schema(description = "회차 누적 실현손익(원)") BigInteger realizedPnl,
        @Schema(description = "예약분 포함 보유 현금과 총평가금액의 합(원)") BigInteger totalAssets) {
    public PortfolioResponse {
        holdings = List.copyOf(holdings);
        pendingOrders = List.copyOf(pendingOrders);
    }
}
