package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.sandbox.ExactAmount;
import com.trade101.domain.tutor.sandbox.Holding;
import com.trade101.domain.tutor.sandbox.PortfolioValuation.HoldingValuation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.BigInteger;

public record HoldingResponse(String symbol, int quantity, int reservedQuantity,
        @Schema(description = "남은 주식 매입금액(원)") BigInteger purchaseAmount,
        @Schema(description = "평균단가(원)") BigInteger averagePrice,
        @Schema(description = "예약 수량을 포함한 평가금액(원)") BigInteger marketValue,
        @Schema(description = "평가손익(원)") BigInteger unrealizedPnl,
        @Schema(description = "매입금액 대비 평가손익(%)") BigDecimal returnRate,
        @Schema(description = "현금을 제외한 평가금액 비중(%)") BigDecimal weight) {

    public static HoldingResponse from(HoldingValuation value, ExactAmount totalMarketValue) {
        Holding holding = value.holding();
        return new HoldingResponse(holding.symbol(), holding.quantity(), holding.reservedQuantity(),
                holding.purchaseAmount().won(), holding.averagePrice().won(), value.marketValue().won(),
                value.unrealizedPnl().won(), value.returnRate(), value.weight(totalMarketValue));
    }
}
