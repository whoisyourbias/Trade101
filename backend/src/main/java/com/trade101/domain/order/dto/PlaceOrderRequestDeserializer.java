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
                case "stockCode" -> stockCode = OrderRequestJson.string(parser, context, PlaceOrderRequest.class, fieldName);
                case "orderType" -> orderType = OrderRequestJson.string(parser, context, PlaceOrderRequest.class, fieldName);
                case "quantity" -> quantity = OrderRequestJson.integer(parser, context, PlaceOrderRequest.class, fieldName);
                case "price" -> price = OrderRequestJson.integer(parser, context, PlaceOrderRequest.class, fieldName);
                default -> parser.skipChildren();
            }
        }
        return new PlaceOrderRequest(stockCode, orderType, quantity, price);
    }
}
