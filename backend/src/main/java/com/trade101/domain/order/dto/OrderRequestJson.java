package com.trade101.domain.order.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;

final class OrderRequestJson {
    private OrderRequestJson() {}

    static String string(JsonParser parser, DeserializationContext context, Class<?> requestType, String fieldName) {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return context.reportInputMismatch(requestType, "%s는 문자열이어야 합니다.", fieldName);
        }
        return parser.getString();
    }

    static Long integer(JsonParser parser, DeserializationContext context, Class<?> requestType, String fieldName) {
        if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
            return context.reportInputMismatch(requestType, "%s는 정수여야 합니다.", fieldName);
        }
        return parser.getLongValue();
    }
}
