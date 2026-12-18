package com.trade101.domain.account.gateway;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface AccountQueryGateway {
    Deposit getDeposit(Long memberId);
    BalancePage getBalance(Long memberId, Optional<String> cursor);

    record BalancePage(BalanceSummary summary, List<Holding> holdings, String nextCursor) {
        public BalancePage {
            holdings = List.copyOf(holdings);
        }
    }
    record BalanceSummary(
            @Schema(description = "총매입금액(원).",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "1000000")
            BigDecimal totalPurchaseAmount,
            @Schema(description = "총평가금액(원). 현금은 포함하지 않습니다.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "1012500")
            BigDecimal totalEvaluationAmount,
            @Schema(description = "총평가손익(원). 손실이면 음수입니다.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "12500")
            BigDecimal totalEvaluationProfitLoss,
            @Schema(description = "총수익률(%). 1.25는 1.25%입니다.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "1.25")
            BigDecimal totalProfitRatePercent) {}
    record Holding(
            @Schema(description = "6자리 종목코드. 영문 대문자와 숫자로 되어 있으며 앞자리 0을 유지한 문자열입니다.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "005930")
            String stockCode,
            @Schema(description = "종목명.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "삼성전자")
            String stockName,
            @Schema(description = "보유수량(주).",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "10")
            Long holdingQuantity,
            @Schema(description = "매매가능수량(주). 실제 주문 시점에는 달라질 수 있습니다.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "10")
            Long availableOrderQuantity,
            @Schema(description = "매입가(원).",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "65000")
            BigDecimal purchasePrice,
            @Schema(description = "현재가(원). 등락 방향 부호 없는 금액입니다.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "66000")
            BigDecimal currentPrice,
            @Schema(description = "매입금액(원).",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "650000")
            BigDecimal purchaseAmount,
            @Schema(description = "평가금액(원).",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "660000")
            BigDecimal evaluationAmount,
            @Schema(description = "평가손익(원). 손실이면 음수입니다.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "10000")
            BigDecimal evaluationProfitLoss,
            @Schema(description = "수익률(%). -1.25는 -1.25%입니다.",
                    requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "1.25")
            BigDecimal profitRatePercent) {}

    record Deposit(BigDecimal depositAmount, BigDecimal availableOrderAmount,
                   BigDecimal estimatedDepositD1, BigDecimal estimatedDepositD2) {}
}
