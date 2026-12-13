package com.trade101.domain.account.gateway;

import java.math.BigDecimal;

public interface AccountQueryGateway {
    Deposit getDeposit(Long memberId);

    record Deposit(BigDecimal depositAmount, BigDecimal availableOrderAmount,
                   BigDecimal estimatedDepositD1, BigDecimal estimatedDepositD2) {}
}
