package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.AdditionalPropertiesValue;

@Schema(requiredProperties = {"id", "name"}, additionalProperties = AdditionalPropertiesValue.FALSE)
public record ConceptResponse(
        @Schema(minLength = 1) String id,
        @Schema(minLength = 1, pattern = "\\S") String name) {
}
