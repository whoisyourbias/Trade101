package com.trade101.domain.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.annotation.JsonDeserialize;

@JsonDeserialize(using = PlaceOrderRequestDeserializer.class)
@Schema(description = "KRX 국내주식 모의투자 주문. 시장가에서는 price 필드를 생략해야 합니다.")
public record PlaceOrderRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = "^[0-9A-Z]{6}$", example = "005930") String stockCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"LIMIT", "MARKET"}) String orderType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "999999999999") Long quantity,
        @Schema(description = "지정가만 필수. 시장가에서는 null도 금지", minimum = "1", maximum = "999999999999") Long price) {}
