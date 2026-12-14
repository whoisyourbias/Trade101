package com.trade101.domain.account.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;

public record AccountDepositResponse(
        @Schema(description = "예수금(원).",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "1000000")
        BigDecimal depositAmount,
        @Schema(description = "주문에 사용할 수 있는 금액(원).",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "850000")
        BigDecimal availableOrderAmount,
        @Schema(description = "D+1 추정예수금(원).",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "900000")
        BigDecimal estimatedDepositD1,
        @Schema(description = "D+2 추정예수금(원).",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "900000")
        BigDecimal estimatedDepositD2,
        @Schema(description = "서버 조회 완료 시각(UTC, RFC 3339). 데이터 생성 시각은 아닙니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-12-13T00:00:00Z")
        Instant queriedAt) {}
