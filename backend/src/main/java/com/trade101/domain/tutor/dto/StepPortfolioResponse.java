package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "단계 진입 tick까지 체결을 반영한 가상 잔고")
public record StepPortfolioResponse(String stepId, PortfolioResponse portfolio) {
}
