package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(requiredProperties = {"areas"})
public record TutorHomeResponse(
        @ArraySchema(minItems = 5, maxItems = 5,
                arraySchema = @Schema(description = "BASIC, ORDER, SETTLEMENT, PORTFOLIO, CHART 순서의 전체 영역"))
        List<TutorHomeAreaResponse> areas) {
    public TutorHomeResponse {
        areas = List.copyOf(areas);
    }
}
