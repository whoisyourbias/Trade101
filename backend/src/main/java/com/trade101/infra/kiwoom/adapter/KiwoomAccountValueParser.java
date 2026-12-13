package com.trade101.infra.kiwoom.adapter;

import com.trade101.infra.kiwoom.error.KiwoomException;
import java.math.BigDecimal;
import tools.jackson.databind.JsonNode;

final class KiwoomAccountValueParser {
    private KiwoomAccountValueParser() {}

    static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw KiwoomException.upstream();
        }
        String raw = value.stringValue();
        return raw.isBlank() ? null : raw;
    }

    static BigDecimal decimal(JsonNode body, String field) {
        String raw = text(body, field);
        if (raw == null) {
            return null;
        }
        if (!raw.matches("[+-]?[0-9]+(?:\\.[0-9]+)?")) {
            throw KiwoomException.upstream();
        }
        return new BigDecimal(raw);
    }
}
