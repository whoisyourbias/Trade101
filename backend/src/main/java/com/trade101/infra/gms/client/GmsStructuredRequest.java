package com.trade101.infra.gms.client;

import tools.jackson.databind.JsonNode;

public record GmsStructuredRequest(
        String instructions,
        String input,
        String schemaName,
        JsonNode jsonSchema,
        int maxInputLength) {
    public GmsStructuredRequest {
        if (maxInputLength <= 0) {
            throw new IllegalArgumentException("GMS structured maxInputLength must be positive");
        }
    }
}
