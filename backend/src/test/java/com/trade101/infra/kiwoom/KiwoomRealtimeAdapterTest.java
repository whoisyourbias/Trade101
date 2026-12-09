package com.trade101.infra.kiwoom;

import com.trade101.domain.account.gateway.HoldingUpdateReceived;
import com.trade101.domain.order.gateway.OrderSide;
import com.trade101.domain.order.gateway.OrderUpdateReceived;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.gateway.TradeSide;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.infra.kiwoom.adapter.KiwoomRealtimeAdapter;
import com.trade101.infra.kiwoom.websocket.KiwoomRealtimeProblem.Reason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class KiwoomRealtimeAdapterTest {
    private static final Instant RECEIVED_AT = Instant.parse("2026-12-05T00:40:22.123Z");
    private static final EventAudience MEMBER = EventAudience.member(7);
    private final KiwoomRealtimeAdapter adapter = new KiwoomRealtimeAdapter(Clock.fixed(RECEIVED_AT, ZoneOffset.UTC));

    @Test
    @DisplayName("주식체결은 가격 절댓값과 등락 및 체결 매수 방향을 각각 변환한다")
    void convert_mapsStockTrade_specExample() throws Exception {
        // given
        var message = message("0B");

        // when
        var result = adapter.convert(message, EventAudience.service());
        var event = result.events().get(0);
        var data = (StockTradeReceived) event.data();

        // then
        assertTrue(result.problems().isEmpty());
        assertEquals(RealtimeEvent.Type.STOCK_TRADE, event.type());
        assertEquals(EventAudience.service(), event.audience());
        assertEquals(RECEIVED_AT, event.receivedAt());
        assertEquals(new StockTradeReceived("005930", "005930", StockTradeReceived.Exchange.KRX,
                LocalTime.of(16, 52, 8), new BigDecimal("20800"), StockTradeReceived.PriceMovement.DOWN,
                new BigDecimal("-50"), new BigDecimal("-0.24"), 82L, TradeSide.BUY, 30379732L), data);
    }

    @Test
    @DisplayName("접수 주문의 앞자리 0과 시장가 0을 보존하고 빈 체결 정보는 null로 바꾼다")
    void convert_mapsReceivedOrder_specExample() throws Exception {
        // given
        var message = message("00");

        // when
        var result = adapter.convert(message, MEMBER);

        // then
        assertTrue(result.problems().isEmpty());
        assertEquals(RealtimeEvent.Type.ORDER_UPDATE, result.events().get(0).type());
        assertEquals(MEMBER, result.events().get(0).audience());
        assertEquals(new OrderUpdateReceived("0000018", null, "005930",
                OrderUpdateReceived.Status.RECEIVED, OrderSide.BUY, OrderUpdateReceived.Action.NEW,
                1L, BigDecimal.ZERO, 1L, null, null, null, null, null, LocalTime.of(9, 40, 22)),
                result.events().get(0).data());
    }

    @Test
    @DisplayName("잔고의 가격과 수량 및 매입금액을 독립적으로 변환한다")
    void convert_mapsHolding_specExample() throws Exception {
        // given
        var message = message("04");

        // when
        var result = adapter.convert(message, MEMBER);

        // then
        assertTrue(result.problems().isEmpty());
        assertEquals(RealtimeEvent.Type.HOLDING_UPDATE, result.events().get(0).type());
        assertEquals(new HoldingUpdateReceived("005930", new BigDecimal("60150"), 102L, 102L,
                new BigDecimal("154116"), new BigDecimal("15719834")), result.events().get(0).data());
    }

    @Test
    @DisplayName("부분체결의 누적량과 단위량 및 평균가격과 단위가격을 구분한다")
    void convert_separatesCumulativeAndExecution_partialFill() throws Exception {
        // given
        var message = message("00");
        var values = values(message);
        values.put("913", "체결");
        values.put("900", "10");
        values.put("902", "5");
        values.put("911", "5");
        values.put("910", "60010.50");
        values.put("909", "0000023");
        values.put("914", "60020");
        values.put("915", "2");
        values.put("904", "0000010");

        // when
        var data = (OrderUpdateReceived) adapter.convert(message, MEMBER).events().get(0).data();

        // then
        assertEquals(OrderUpdateReceived.Status.EXECUTED, data.status());
        assertEquals(5L, data.remainingQuantity());
        assertEquals(5L, data.cumulativeFilledQuantity());
        assertEquals(2L, data.executionQuantity());
        assertEquals(new BigDecimal("60010.50"), data.averageFilledPrice());
        assertEquals(new BigDecimal("60020"), data.executionPrice());
        assertEquals("0000023", data.executionNumber());
        assertEquals("0000010", data.originalOrderNumber());
    }

    @ParameterizedTest
    @CsvSource({"1,LIMIT_UP", "2,UP", "3,FLAT", "4,LIMIT_DOWN", "5,DOWN", "9,UNKNOWN"})
    @DisplayName("전일대비기호를 내부 등락 상태로 변환한다")
    void convert_mapsPriceMovement_movementCode(String code, StockTradeReceived.PriceMovement expected) throws Exception {
        // given
        var message = message("0B");
        values(message).put("25", code);

        // when
        var data = (StockTradeReceived) adapter.convert(message, MEMBER).events().get(0).data();

        // then
        assertEquals(expected, data.priceMovement());
    }

    @ParameterizedTest
    @CsvSource({"+00082,82,BUY", "-00082,82,SELL", "00082,82,UNKNOWN", "0,0,UNKNOWN"})
    @DisplayName("체결량의 부호는 매매 방향으로 분리하고 수량은 절댓값으로 변환한다")
    void convert_separatesTradeSide_signedQuantity(String value, long quantity, TradeSide expected) throws Exception {
        // given
        var message = message("0B");
        values(message).put("15", value);

        // when
        var data = (StockTradeReceived) adapter.convert(message, MEMBER).events().get(0).data();

        // then
        assertEquals(quantity, data.tradeQuantity());
        assertEquals(expected, data.tradeSide());
    }

    @ParameterizedTest
    @CsvSource({"접수,RECEIVED", "확인,CONFIRMED", "체결,EXECUTED", "취소,CANCELLED", "거부,REJECTED", "새상태,UNKNOWN"})
    @DisplayName("주문 상태를 변환하고 알 수 없는 상태는 추측하지 않는다")
    void convert_mapsOrderStatus_statusLabel(String label, OrderUpdateReceived.Status expected) throws Exception {
        // given
        var message = message("00");
        values(message).put("913", label);

        // when
        var data = (OrderUpdateReceived) adapter.convert(message, MEMBER).events().get(0).data();

        // then
        assertEquals(expected, data.status());
    }

    @ParameterizedTest
    @CsvSource({"+매수,NEW", "-매도,NEW", "-매수정정,MODIFY", "+매도정정,MODIFY", "매수취소,CANCEL", "매도취소,CANCEL", "새구분,UNKNOWN"})
    @DisplayName("표시 부호와 무관하게 주문 종류를 분류하고 매도수 FID로 방향을 정한다")
    void convert_mapsOrderAction_orderLabel(String label, OrderUpdateReceived.Action expected) throws Exception {
        // given
        var message = message("00");
        values(message).put("905", label);
        values(message).put("907", "1");

        // when
        var data = (OrderUpdateReceived) adapter.convert(message, MEMBER).events().get(0).data();

        // then
        assertEquals(expected, data.action());
        assertEquals(OrderSide.SELL, data.side());
    }

    @Test
    @DisplayName("공백과 누락된 선택 필드는 null로 변환하고 실제 0은 유지한다")
    void convert_preservesAbsenceAndZero_optionalFieldsEmpty() throws Exception {
        // given
        var message = message("04");
        var values = values(message);
        values.put("10", "  ");
        values.put("930", "000");
        values.remove("933");
        values.put("931", "");
        values.put("932", "0");

        // when
        var data = (HoldingUpdateReceived) adapter.convert(message, MEMBER).events().get(0).data();

        // then
        assertNull(data.currentPrice());
        assertEquals(0L, data.holdingQuantity());
        assertNull(data.availableOrderQuantity());
        assertNull(data.purchaseUnitPrice());
        assertEquals(BigDecimal.ZERO, data.totalPurchaseAmount());
    }

    @ParameterizedTest
    @CsvSource({"0B,10", "00,9203", "00,913", "04,930"})
    @DisplayName("필수 FID가 누락되거나 공백이면 해당 이벤트를 만들지 않는다")
    void convert_rejectsMissingRequiredField_requiredFidAbsent(String type, String fid) throws Exception {
        // given
        var missing = message(type);
        values(missing).remove(fid);
        var blank = message(type);
        values(blank).put(fid, " ");

        // when
        var missingResult = adapter.convert(missing, MEMBER);
        var blankResult = adapter.convert(blank, MEMBER);

        // then
        assertTrue(missingResult.events().isEmpty());
        assertTrue(blankResult.events().isEmpty());
        assertEquals(Reason.MISSING_REQUIRED_FIELD, missingResult.problems().get(0).reason());
        assertEquals(Reason.MISSING_REQUIRED_FIELD, blankResult.problems().get(0).reason());
    }

    @ParameterizedTest
    @CsvSource({"0B,10,NaN", "0B,12,1e3", "0B,15,3.5", "0B,15,-9223372036854775808",
            "0B,13,9223372036854775808", "0B,20,240000", "0B,20,126000", "0B,20,93000",
            "00,901,-100", "00,902,-1", "00,909,not-a-number", "04,930,-1", "04,931,garbage"})
    @DisplayName("형식 오류와 음수 불가 값 및 수량 범위 초과는 항목 실패로 반환한다")
    void convert_rejectsInvalidValue_malformedField(String type, String fid, String value) throws Exception {
        // given
        var message = message(type);
        values(message).put(fid, value);

        // when
        var result = adapter.convert(message, MEMBER);

        // then
        assertTrue(result.events().isEmpty());
        assertEquals(Reason.INVALID_VALUE, result.problems().get(0).reason());
    }

    @ParameterizedTest
    @CsvSource({"005930,KRX,KRX", "005930,NXT,NXT", "005930_NX,NXT,NXT", "005930_AL,'',SOR", "005930,new-exchange,UNKNOWN"})
    @DisplayName("종목의 거래소 접미 정보를 분리하고 명시된 거래소를 변환한다")
    void convert_mapsExchange_stockCodeSuffix(String code, String exchange, StockTradeReceived.Exchange expected) throws Exception {
        // given
        var message = message("0B");
        item(message).put("item", code);
        values(message).put("9081", exchange);

        // when
        var data = (StockTradeReceived) adapter.convert(message, MEMBER).events().get(0).data();

        // then
        assertEquals("005930", data.stockCode());
        assertEquals(expected, data.exchange());
    }

    @Test
    @DisplayName("거래소와 종목 식별자가 충돌하면 어느 한쪽을 임의로 선택하지 않는다")
    void convert_rejectsConflict_identifiersDisagree() throws Exception {
        // given
        var stock = message("0B");
        item(stock).put("item", "005930_NX");
        var order = message("00");
        values(order).put("9001", "000660");

        // when
        var stockResult = adapter.convert(stock, MEMBER);
        var orderResult = adapter.convert(order, MEMBER);

        // then
        assertEquals(Reason.CONFLICTING_VALUES, stockResult.problems().get(0).reason());
        assertEquals(Reason.CONFLICTING_VALUES, orderResult.problems().get(0).reason());
        assertTrue(stockResult.events().isEmpty());
        assertTrue(orderResult.events().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"00", "04"})
    @DisplayName("계좌 이벤트는 계좌번호가 없어도 연결 소유 회원에게만 귀속된다")
    void convert_usesConnectionOwner_accountNumberMissing(String type) throws Exception {
        // given
        var message = message(type);
        values(message).remove("9201");
        item(message).remove("item");

        // when
        var memberResult = adapter.convert(message, MEMBER);
        var serviceResult = adapter.convert(message, EventAudience.service());

        // then
        assertEquals(MEMBER, memberResult.events().get(0).audience());
        assertTrue(serviceResult.events().isEmpty());
        assertEquals(Reason.OWNER_MISMATCH, serviceResult.problems().get(0).reason());
    }

    @Test
    @DisplayName("혼합 메시지의 정상 항목은 같은 수신 시각으로 변환하고 이후 메시지도 계속 처리한다")
    void convert_isolatesItemFailures_mixedMessage() throws Exception {
        // given
        var message = message("0B");
        var data = message.putArray("data");
        data.add(item(message("0B")));
        var invalid = message("00");
        values(invalid).put("900", "invalid");
        data.add(item(invalid));
        data.add(MAPPER.createObjectNode().put("type", "04"));
        var unknown = item(message("0B"));
        unknown.put("type", "0b");
        data.add(unknown);
        data.add(item(message("04")));
        Instant captured = RECEIVED_AT.minusSeconds(10);

        // when
        var result = adapter.convert(message, MEMBER, captured);
        var next = adapter.convert(message("00"), MEMBER);

        // then
        assertEquals(2, result.events().size());
        assertEquals(RealtimeEvent.Type.STOCK_TRADE, result.events().get(0).type());
        assertEquals(RealtimeEvent.Type.HOLDING_UPDATE, result.events().get(1).type());
        assertTrue(result.events().stream().allMatch(event -> event.receivedAt().equals(captured)));
        assertEquals(java.util.List.of(1, 2, 3), result.problems().stream().map(problem -> problem.index()).toList());
        assertEquals(Reason.INVALID_VALUE, result.problems().get(0).reason());
        assertEquals(Reason.INVALID_STRUCTURE, result.problems().get(1).reason());
        assertEquals(Reason.UNSUPPORTED_TYPE, result.problems().get(2).reason());
        assertEquals(1, next.events().size());
        assertThrows(UnsupportedOperationException.class, () -> result.events().clear());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0B", "00", "04"})
    @DisplayName("내부 이벤트와 실패 진단에는 원문과 민감정보 및 불필요한 FID가 없다")
    void convert_excludesSensitiveData_unknownAndAccountFields(String type) throws Exception {
        // given
        var message = message(type);
        values(message).put("9201", "private-account");
        values(message).put("9205", "private-employee");
        values(message).put("unknown", "private-token-and-key");
        item(message).put("name", "private-name");

        // when
        var result = adapter.convert(message, MEMBER);
        String serialized = MAPPER.writeValueAsString(result.events().get(0));
        String diagnostics = result.toString();
        var json = MAPPER.readTree(serialized);

        // then
        assertEquals(Set.of("type", "audience", "receivedAt", "data"), json.propertyNames());
        for (String secret : Set.of("private-account", "private-employee", "private-token-and-key", "private-name", "9201", "values")) {
            assertFalse(serialized.contains(secret), serialized);
            assertFalse(diagnostics.contains(secret), diagnostics);
        }
        assertEquals(RECEIVED_AT.toString(), json.path("receivedAt").asText());
        assertEquals(type.equals("00") ? "0000018" : "005930",
                json.path("data").path(type.equals("00") ? "orderNumber" : "stockCode").asText());
    }

    @ParameterizedTest
    @CsvSource({"0B,10", "00,9203", "04,930"})
    @DisplayName("잘못된 필드 값에 비밀 문자열이 있어도 진단에는 고정된 사유만 남긴다")
    void convert_redactsFailure_sensitiveValueMalformed(String type, String fid) throws Exception {
        // given
        var message = message(type);
        values(message).put(fid, "private-token-value");

        // when
        var result = adapter.convert(message, MEMBER);

        // then
        assertTrue(result.events().isEmpty());
        assertEquals(Reason.INVALID_VALUE, result.problems().get(0).reason());
        assertFalse(result.toString().contains("private-token-value"));
        assertFalse(MAPPER.writeValueAsString(result).contains("private-token-value"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"00", "04"})
    @DisplayName("종목 식별자가 모두 없으면 실패하고 명세에 없는 접두어를 임의로 제거하지 않는다")
    void convert_rejectsMissingOrUndocumentedSymbol_accountItem(String type) throws Exception {
        // given
        var missing = message(type);
        item(missing).remove("item");
        values(missing).remove("9001");
        var prefixed = message(type);
        item(prefixed).put("item", "A005930");
        values(prefixed).put("9001", "A005930");

        // when
        var missingResult = adapter.convert(missing, MEMBER);
        var prefixedResult = adapter.convert(prefixed, MEMBER);

        // then
        assertEquals(Reason.MISSING_REQUIRED_FIELD, missingResult.problems().get(0).reason());
        assertEquals(Reason.INVALID_VALUE, prefixedResult.problems().get(0).reason());
    }

    @Test
    @DisplayName("누락된 선택 시세 정보와 알 수 없는 매도수 구분은 값을 추측하지 않는다")
    void convert_preservesUnknown_optionalFieldsMissing() throws Exception {
        // given
        var stock = message("0B");
        for (String fid : Set.of("20", "11", "12", "15", "13", "25", "9081")) {
            values(stock).remove(fid);
        }
        var order = message("00");
        values(order).put("907", "9");
        values(order).remove("905");

        // when
        var stockData = (StockTradeReceived) adapter.convert(stock, MEMBER).events().get(0).data();
        var orderData = (OrderUpdateReceived) adapter.convert(order, MEMBER).events().get(0).data();

        // then
        assertNull(stockData.tradeTime());
        assertNull(stockData.changeAmount());
        assertNull(stockData.changeRatePercent());
        assertNull(stockData.tradeQuantity());
        assertNull(stockData.cumulativeVolume());
        assertEquals(StockTradeReceived.PriceMovement.UNKNOWN, stockData.priceMovement());
        assertEquals(TradeSide.UNKNOWN, stockData.tradeSide());
        assertEquals(OrderSide.UNKNOWN, orderData.side());
        assertEquals(OrderUpdateReceived.Action.UNKNOWN, orderData.action());
    }

    @ParameterizedTest
    @ValueSource(strings = {"00", "04"})
    @DisplayName("접미어 없는 종목코드는 같은 기본 종목코드의 거래소 접미어와 함께 사용할 수 있다")
    void convert_normalizesStockCode_accountCodeHasNoSuffix(String type) throws Exception {
        // given
        var message = message(type);
        item(message).put("item", "005930_NX");

        // when
        var result = adapter.convert(message, MEMBER);
        var json = MAPPER.readTree(MAPPER.writeValueAsString(result.events().get(0)));

        // then
        assertTrue(result.problems().isEmpty());
        assertEquals("005930", json.path("data").path("stockCode").asText());
    }
}
