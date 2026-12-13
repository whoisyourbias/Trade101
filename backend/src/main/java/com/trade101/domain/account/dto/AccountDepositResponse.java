package com.trade101.domain.account.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record AccountDepositResponse(BigDecimal depositAmount, BigDecimal availableOrderAmount,
        BigDecimal estimatedDepositD1, BigDecimal estimatedDepositD2, Instant queriedAt) {}
