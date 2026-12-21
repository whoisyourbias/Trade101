package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "가상 종목과 tick별 고정 가격")
public record ScenarioStockResponse(
        @Schema(description = "가상 종목 식별자", example = "AAA") String symbol,
        @Schema(description = "가상 종목 이름", example = "가상전자") String name,
        @Schema(description = "배열 인덱스가 tick인 가격 목록(원)") List<Long> prices) {
    public ScenarioStockResponse {
        prices = List.copyOf(prices);
    }
}
