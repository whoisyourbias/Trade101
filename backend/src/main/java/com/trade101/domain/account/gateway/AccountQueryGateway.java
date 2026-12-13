package com.trade101.domain.account.gateway;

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
    record BalanceSummary(BigDecimal totalPurchaseAmount, BigDecimal totalEvaluationAmount,
            BigDecimal totalEvaluationProfitLoss, BigDecimal totalProfitRatePercent) {}
    record Holding(String stockCode, String stockName, Long holdingQuantity, Long availableOrderQuantity,
            BigDecimal purchasePrice, BigDecimal currentPrice, BigDecimal purchaseAmount,
            BigDecimal evaluationAmount, BigDecimal evaluationProfitLoss, BigDecimal profitRatePercent) {}

    record Deposit(BigDecimal depositAmount, BigDecimal availableOrderAmount,
                   BigDecimal estimatedDepositD1, BigDecimal estimatedDepositD2) {}
}
