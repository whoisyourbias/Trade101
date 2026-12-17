package com.trade101.infra.kiwoom.client;

import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import tools.jackson.databind.JsonNode;

public record KiwoomPage(JsonNode body, Optional<String> nextKey, boolean confirmedEnd) {
    public KiwoomPage(JsonNode body, Optional<String> nextKey) {
        this(body, nextKey, nextKey.isEmpty());
    }
    static KiwoomPage from(JsonNode body, HttpHeaders headers) {
        String continuation = headers.getFirst("cont-yn");
        if (!"Y".equals(continuation)) {
            String key = headers.getFirst("next-key");
            return new KiwoomPage(body, Optional.empty(), "N".equals(continuation) && (key == null || key.isBlank()));
        }
        String key = headers.getFirst("next-key");
        if (key == null || key.isBlank()) {
            throw KiwoomException.upstream();
        }
        return new KiwoomPage(body, Optional.of(key), false);
    }
}
