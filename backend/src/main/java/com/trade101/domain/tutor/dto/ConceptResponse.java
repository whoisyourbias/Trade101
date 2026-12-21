package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"id", "name"})
public record ConceptResponse(
        @Schema(minLength = 1) String id,
        @Schema(minLength = 1, pattern = "\\S") String name) {
}
