package com.trade101.domain.order.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

public abstract class OrderChangeRequestDeserializer<T> extends ValueDeserializer<T> {
    private final Class<T> requestType;
    private final boolean allowsPrice;

    private OrderChangeRequestDeserializer(Class<T> requestType, boolean allowsPrice) {
        this.requestType = requestType;
        this.allowsPrice = allowsPrice;
    }

    @Override
    public T deserialize(JsonParser parser, DeserializationContext context) {
        if (!parser.hasToken(JsonToken.START_OBJECT)) {
            return context.reportInputMismatch(requestType, "주문 본문은 JSON 객체여야 합니다.");
        }
        String stockCode = null;
        Long quantity = null;
        Long price = null;
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (!parser.hasToken(JsonToken.PROPERTY_NAME)) {
                return context.reportInputMismatch(requestType, "주문 필드 이름이 필요합니다.");
            }
            String fieldName = parser.currentName();
            parser.nextToken();
            switch (fieldName) {
                case "stockCode" -> stockCode = OrderRequestJson.string(parser, context, requestType, fieldName);
                case "quantity" -> quantity = OrderRequestJson.integer(parser, context, requestType, fieldName);
                case "price" -> {
                    if (!allowsPrice) {
                        return context.reportInputMismatch(requestType, "취소에는 가격을 지정할 수 없습니다.");
                    }
                    price = OrderRequestJson.integer(parser, context, requestType, fieldName);
                }
                default -> {
                    return context.reportInputMismatch(requestType, "허용되지 않은 주문 필드입니다.");
                }
            }
        }
        return request(stockCode, quantity, price);
    }

    abstract T request(String stockCode, Long quantity, Long price);

    public static final class Amend extends OrderChangeRequestDeserializer<AmendOrderRequest> {
        public Amend() {
            super(AmendOrderRequest.class, true);
        }

        @Override
        AmendOrderRequest request(String stockCode, Long quantity, Long price) {
            return new AmendOrderRequest(stockCode, quantity, price);
        }
    }

    public static final class Cancel extends OrderChangeRequestDeserializer<CancelOrderRequest> {
        public Cancel() {
            super(CancelOrderRequest.class, false);
        }

        @Override
        CancelOrderRequest request(String stockCode, Long quantity, Long price) {
            return new CancelOrderRequest(stockCode, quantity);
        }
    }
}
