package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "고정 가격 흐름과 초기 가상 현금")
public record ScenarioResponse(
        @Schema(description = "초기 가상 현금(원)", example = "1000000") long initialCash,
        @Schema(description = "시나리오의 가상 종목") List<ScenarioStockResponse> stocks) {
    public ScenarioResponse {
        stocks = List.copyOf(stocks);
    }
}
