package com.trade101.domain.order.dto;

import com.trade101.domain.order.gateway.OrderSide;
import com.trade101.domain.order.gateway.OrderQueryGateway.OrderExecution;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

public record OrderExecutionsResponse(
        @Schema(description = "이번 페이지의 내역. 없으면 []입니다.", requiredMode = Schema.RequiredMode.REQUIRED)
        List<Item> items,
        @Schema(description = "다음 페이지가 있으면 true, 마지막 페이지이면 false.",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
        boolean hasMore,
        @Schema(description = "다음 요청의 cursor에 보낼 원문. URL 인코딩해서 전달하며 마지막 페이지이면 null입니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "a+b/==")
        String nextCursor) {
    public OrderExecutionsResponse {
        items = List.copyOf(items);
    }

    @Schema(name = "OrderExecutionItem", description = "체결 내역. 받지 못한 필드 값은 null입니다.")
    public record Item(
        @Schema(description = "주문번호. 앞자리 0을 보존하세요.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "0000037")
        String orderNumber,
        @Schema(description = "원주문번호. 원주문이 없으면 null입니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "0000012")
        String originalOrderNumber,
        @Schema(description = "숫자·영문 대문자 6자리 종목코드.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "005930")
        String stockCode,
        @Schema(description = "종목명.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "삼성전자")
        String stockName,
        @Schema(description = "매수 BUY, 매도 SELL, 알 수 없는 구분 UNKNOWN. 원본 구분이 없으면 null입니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "BUY")
        OrderSide side,
        @Schema(description = "주문구분. 색상용 선행 부호를 제거한 라벨입니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "매수정정")
        String orderCategory,
        @Schema(description = "매매구분 라벨. 보통·시장가 외의 값도 반환될 수 있습니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "보통")
        String orderTypeLabel,
        @Schema(description = "주문상태 라벨. 주문 로그·실시간 이벤트 상태와 구분하세요.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "접수")
        String orderStatusLabel,
        @Schema(description = "주문수량(주).",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "3")
        Long orderQuantity,
        @Schema(description = "주문가격(원).",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "70000")
        BigDecimal orderPrice,
        @Schema(description = "미체결 잔량(주).",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "1")
        Long remainingQuantity,
        @Schema(description = "체결가(원).",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "70000")
        BigDecimal filledPrice,
        @Schema(description = "체결량(주). 개별 체결 수량·누적 수량 여부를 보장하지 않습니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "2")
        Long filledQuantity,
        @Schema(description = "주문시간(HHmmss). 체결시각이 아니며 날짜·시간대를 보충하지 않습니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "090001")
        String orderedTime) {
        public static Item from(OrderExecution value) {
            return new Item(value.orderNumber(), value.originalOrderNumber(), value.stockCode(), value.stockName(),
                    value.side(), value.orderCategory(), value.orderTypeLabel(), value.orderStatusLabel(),
                    value.orderQuantity(), value.orderPrice(), value.remainingQuantity(), value.filledPrice(),
                    value.filledQuantity(), value.orderedTime());
        }
    }
}
