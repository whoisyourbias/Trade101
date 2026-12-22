package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.StringToClassMapItem;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.AdditionalPropertiesValue;
import java.util.List;

@Schema(requiredProperties = {"areas"}, additionalProperties = AdditionalPropertiesValue.FALSE)
public record TutorHomeResponse(
        @ArraySchema(minItems = 5, maxItems = 5,
                arraySchema = @Schema(description = "BASIC, ORDER, SETTLEMENT, PORTFOLIO, CHART 순서의 전체 영역"),
                prefixItems = {
                    @Schema(allOf = TutorHomeAreaResponse.class,
                            properties = @StringToClassMapItem(key = "area", value = Basic.class)),
                    @Schema(allOf = TutorHomeAreaResponse.class,
                            properties = @StringToClassMapItem(key = "area", value = Order.class)),
                    @Schema(allOf = TutorHomeAreaResponse.class,
                            properties = @StringToClassMapItem(key = "area", value = Settlement.class)),
                    @Schema(allOf = TutorHomeAreaResponse.class,
                            properties = @StringToClassMapItem(key = "area", value = Portfolio.class)),
                    @Schema(allOf = TutorHomeAreaResponse.class,
                            properties = @StringToClassMapItem(key = "area", value = Chart.class))
                })
        List<TutorHomeAreaResponse> areas) {
    public TutorHomeResponse {
        areas = List.copyOf(areas);
    }

    // prefixItems는 해당 위치에서 items를 대체하므로 공통 영역 구조와 위치별 고정값을 함께 적용한다.
    @Schema(type = "string", _const = "BASIC")
    private static final class Basic {
    }

    @Schema(type = "string", _const = "ORDER")
    private static final class Order {
    }

    @Schema(type = "string", _const = "SETTLEMENT")
    private static final class Settlement {
    }

    @Schema(type = "string", _const = "PORTFOLIO")
    private static final class Portfolio {
    }

    @Schema(type = "string", _const = "CHART")
    private static final class Chart {
    }
}
