package com.trade101.domain.order.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

public class PlaceOrderRequestDeserializer extends ValueDeserializer<PlaceOrderRequest> {
    @Override
    public PlaceOrderRequest deserialize(JsonParser parser, DeserializationContext context) {
        if (!parser.hasToken(JsonToken.START_OBJECT)) {
            return context.reportInputMismatch(PlaceOrderRequest.class, "주문 본문은 JSON 객체여야 합니다.");
        }
        String stockCode = null;
        String orderType = null;
        Long quantity = null;
        Long price = null;
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (!parser.hasToken(JsonToken.PROPERTY_NAME)) {
                return context.reportInputMismatch(PlaceOrderRequest.class, "주문 필드 이름이 필요합니다.");
            }
            String fieldName = parser.currentName();
            parser.nextToken();
            switch (fieldName) {
                case "stockCode" -> stockCode = string(parser, context, fieldName);
                case "orderType" -> orderType = string(parser, context, fieldName);
                case "quantity" -> quantity = integer(parser, context, fieldName);
                case "price" -> price = integer(parser, context, fieldName);
                default -> parser.skipChildren();
            }
        }
        return new PlaceOrderRequest(stockCode, orderType, quantity, price);
    }

    private String string(JsonParser parser, DeserializationContext context, String fieldName) {
        if (!parser.hasToken(JsonToken.VALUE_STRING)) {
            return context.reportInputMismatch(PlaceOrderRequest.class, "%s는 문자열이어야 합니다.", fieldName);
        }
        return parser.getString();
    }

    private Long integer(JsonParser parser, DeserializationContext context, String fieldName) {
        // 누락된 price는 허용하되 명시적 null은 시장가에서도 허용하지 않는다.
        if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
            return context.reportInputMismatch(PlaceOrderRequest.class, "%s는 정수여야 합니다.", fieldName);
        }
        return parser.getLongValue();
    }
}
