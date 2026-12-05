package com.trade101.infra.kiwoom.client;

import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import tools.jackson.databind.JsonNode;

public record KiwoomPage(JsonNode body, Optional<String> nextKey) {
    static KiwoomPage from(JsonNode body, HttpHeaders headers) {
        if (!"Y".equals(headers.getFirst("cont-yn"))) {
            return new KiwoomPage(body, Optional.empty());
        }
        String key = headers.getFirst("next-key");
        if (key == null || key.isBlank()) {
            throw KiwoomException.upstream();
        }
        return new KiwoomPage(body, Optional.of(key));
    }
}
