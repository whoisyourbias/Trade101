package com.trade101.domain.stock.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "종목 검색 결과. 종목코드 오름차순, 최대 20건이며 일치하는 종목이 없으면 빈 목록입니다.")
public record StockSearchResponse(
        @Schema(description = "검색 결과 목록") List<Item> items) {

    public StockSearchResponse {
        items = List.copyOf(items);
    }

    @Schema(name = "StockSearchItem", description = "검색된 종목")
    public record Item(
            @Schema(description = "종목코드 6자리. 앞자리 0을 보존하며 영문 대문자가 섞일 수 있습니다.", example = "005930")
            String stockCode,
            @Schema(description = "종목명", example = "삼성전자")
            String stockName,
            @Schema(description = "시장", allowableValues = {"KOSPI", "KOSDAQ"}, example = "KOSPI")
            String market) {}
}
