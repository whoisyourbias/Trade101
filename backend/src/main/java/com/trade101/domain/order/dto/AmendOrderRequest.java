package com.trade101.domain.order.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.annotation.JsonDeserialize;

@JsonDeserialize(using = OrderChangeRequestDeserializer.Amend.class)
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public record AmendOrderRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = "[0-9A-Z]{6}", example = "005930") String stockCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0", maximum = "999999999999",
                description = "정정할 잔량. 0은 잔량 전부") Long quantity,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "999999999999",
                description = "새 지정가(원)") Long price) {}
