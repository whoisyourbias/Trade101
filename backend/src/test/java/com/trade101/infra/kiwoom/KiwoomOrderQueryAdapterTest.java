package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.domain.order.gateway.*;
import com.trade101.infra.kiwoom.adapter.KiwoomOrderQueryAdapter;
import com.trade101.infra.kiwoom.api.account.KiwoomAccountApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

class KiwoomOrderQueryAdapterTest extends KiwoomBusinessTestSupport {
    final KiwoomCredentialProvider credentials = mock(KiwoomCredentialProvider.class);
    final KiwoomOrderQueryAdapter gateway = new KiwoomOrderQueryAdapter(credentials, new KiwoomAccountApi(client));

    KiwoomOrderQueryAdapterTest() throws IOException {
        when(credentials.getMemberCredential(1L)).thenReturn(credential);
    }

    static Stream<Arguments> filters() {
        return Stream.of(true, false).flatMap(unfilled -> Stream.of(null, "005930").flatMap(stock ->
                Stream.of(OrderSideFilter.values()).map(side -> Arguments.of(unfilled, stock, side))));
    }

    @ParameterizedTest
    @MethodSource("filters")
    @DisplayName("종목과 방향의 모든 조합을 KRX 요청 필드로 매핑한다")
    void getOrders_mapsFilters_allCombinations(boolean unfilled, String stock, OrderSideFilter side) {
        // given
        enqueueToken("member-token");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        var condition = new OrderQueryCondition(stock, side, Optional.empty());
        // when
        query(unfilled, 1L, condition);
        // then
        var request = server.requests().get(1);
        assertThat(server.requests()).hasSize(2);
        assertThat(request.path()).isEqualTo("/api/dostk/acnt");
        assertThat(request.headers().getFirst("api-id")).isEqualTo(unfilled ? "ka10075" : "ka10076");
        assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer member-token");
        assertThat(request.headers().getFirst("cont-yn")).isNull();
        assertThat(request.headers().getFirst("next-key")).isNull();
        var body = mapper.readTree(request.body());
        assertThat(body.get(unfilled ? "all_stk_tp" : "qry_tp").asText()).isEqualTo(stock == null ? "0" : "1");
        assertThat(body.get(unfilled ? "trde_tp" : "sell_tp").asText()).isEqualTo(switch (side) {
            case ALL -> "0";
            case SELL -> "1";
            case BUY -> "2";
        });
        assertThat(body.get("stex_tp").asText()).isEqualTo("1");
        if (stock == null) {
            assertThat(body.has("stk_cd")).isFalse();
        } else {
            assertThat(body.get("stk_cd").asText()).isEqualTo(stock);
        }
        assertThat(body.has("ord_no")).isFalse();
        assertThat(body.size()).isEqualTo(stock == null ? 3 : 4);
        verify(credentials, never()).getServiceCredential();
    }

    @Test
    @DisplayName("미체결 항목의 주문 정보와 누계금액을 변환하고 목록 중복과 순서를 보존한다")
    void getUnfilled_preservesItems_completeRows() {
        // given
        enqueueToken("token");
        String row = """
                {"ord_no":"0000037","orig_ord_no":"0000000","stk_cd":"005930","stk_nm":"삼성전자",
                 "io_tp_nm":"+매수정정","trde_tp":"조건부지정가","ord_stt":"접수","ord_qty":"0003",
                 "ord_pric":"00070000.25","oso_qty":"0002","cntr_tot_amt":"00070000.25","tm":"090001"}
                """;
        server.enqueue(200, "{\"return_code\":0,\"oso\":[" + row + ",{}," + row + "]}", Duration.ZERO);
        // when
        var result = gateway.getUnfilled(1L, condition(null));
        // then
        assertThat(result.items()).hasSize(3);
        var item = result.items().get(0);
        assertThat(item.orderNumber()).isEqualTo("0000037");
        assertThat(item.originalOrderNumber()).isNull();
        assertThat(item.stockCode()).isEqualTo("005930");
        assertThat(item.stockName()).isEqualTo("삼성전자");
        assertThat(item.side()).isEqualTo(OrderSide.BUY);
        assertThat(item.orderCategory()).isEqualTo("매수정정");
        assertThat(item.orderTypeLabel()).isEqualTo("조건부지정가");
        assertThat(item.orderStatusLabel()).isEqualTo("접수");
        assertThat(item.orderQuantity()).isEqualTo(3);
        assertThat(item.orderPrice()).isEqualByComparingTo("70000.25");
        assertThat(item.remainingQuantity()).isEqualTo(2);
        assertThat(item.cumulativeFilledAmount()).isEqualByComparingTo("70000.25");
        assertThat(item.orderedTime()).isEqualTo("090001");
        assertThat(result.items().get(1).orderNumber()).isNull();
        assertThat(result.items().get(2)).isEqualTo(item);
    }

    @Test
    @DisplayName("체결 항목의 체결가와 체결량 및 주문시간을 정확한 필드에서 가져온다")
    void getExecutions_mapsExecution_completeRow() {
        // given
        enqueueToken("token");
        server.enqueue(200, """
                {"return_code":0,"cntr":[{"ord_no":"0000036","orig_ord_no":"0000012","stk_cd":"005930",
                 "stk_nm":"삼성전자","io_tp_nm":"-매도취소","trde_tp":"시장가","ord_stt":"확인",
                 "ord_qty":"0003","ord_pric":"0","oso_qty":"0","cntr_pric":"00070000",
                 "cntr_qty":"0002","ord_tm":"153815","tm":"111111","cntr_tot_amt":"999"}]}
                """, Duration.ZERO);
        // when
        var item = gateway.getExecutions(1L, condition(null)).items().get(0);
        // then
        assertThat(item.orderNumber()).isEqualTo("0000036");
        assertThat(item.originalOrderNumber()).isEqualTo("0000012");
        assertThat(item.stockCode()).isEqualTo("005930");
        assertThat(item.stockName()).isEqualTo("삼성전자");
        assertThat(item.side()).isEqualTo(OrderSide.SELL);
        assertThat(item.orderCategory()).isEqualTo("매도취소");
        assertThat(item.orderTypeLabel()).isEqualTo("시장가");
        assertThat(item.orderStatusLabel()).isEqualTo("확인");
        assertThat(item.orderQuantity()).isEqualTo(3);
        assertThat(item.orderPrice()).isEqualByComparingTo("0");
        assertThat(item.remainingQuantity()).isZero();
        assertThat(item.filledPrice()).isEqualByComparingTo("70000");
        assertThat(item.filledQuantity()).isEqualTo(2);
        assertThat(item.orderedTime()).isEqualTo("153815");
    }

    @ParameterizedTest
    @CsvSource({"+매수,BUY,매수", "-매도,SELL,매도", "매수신용,BUY,매수신용", "매도정정,SELL,매도정정", "기타,UNKNOWN,기타"})
    @DisplayName("주문구분의 색상 부호와 방향을 분리하고 알 수 없는 라벨도 보존한다")
    void getExecutions_mapsSide_variousLabels(String label, OrderSide side, String category) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"cntr\":[{\"io_tp_nm\":\"" + label + "\"}]}", Duration.ZERO);
        // when
        var item = gateway.getExecutions(1L, condition(null)).items().get(0);
        // then
        assertThat(item.side()).isEqualTo(side);
        assertThat(item.orderCategory()).isEqualTo(category);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("빈 값과 누락은 null이며 실제 0과 구분한다")
    void getOrders_preservesNulls_missingFields(boolean unfilled) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"" + field(unfilled)
                + "\":[{\"io_tp_nm\":\"\",\"ord_qty\":\"0\",\"ord_pric\":null,\"stk_cd\":\"\"}]}", Duration.ZERO);
        // when
        var result = query(unfilled, 1L, condition(null));
        // then
        if (result instanceof OrderQueryGateway.UnfilledPage page) {
            assertThat(page.items().get(0).side()).isNull();
            assertThat(page.items().get(0).orderQuantity()).isZero();
            assertThat(page.items().get(0).orderPrice()).isNull();
            assertThat(page.items().get(0).stockCode()).isNull();
        } else {
            var item = ((OrderQueryGateway.ExecutionPage) result).items().get(0);
            assertThat(item.side()).isNull();
            assertThat(item.orderQuantity()).isZero();
            assertThat(item.orderPrice()).isNull();
            assertThat(item.stockCode()).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("빈 첫 페이지의 다음 키를 전달하고 후속 필터를 유지하며 페이지마다 호출 제한을 적용한다")
    void getOrders_preservesPagination_twoPages(boolean unfilled) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0}", Map.of("cont-yn", "Y", "next-key", "a+b/=="));
        server.enqueue(200, "{\"return_code\":0,\"" + field(unfilled) + "\":null}", Map.of("cont-yn", "N", "next-key", "ignored"));
        // when
        var first = query(unfilled, 1L, condition(null));
        var last = query(unfilled, 1L, condition("a+b/=="));
        // then
        assertThat(cursor(first)).isEqualTo("a+b/==");
        assertThat(cursor(last)).isNull();
        assertThat(server.requests()).hasSize(3);
        var next = server.requests().get(2);
        assertThat(next.headers().getFirst("next-key")).isEqualTo("a+b/==");
        assertThat(next.headers().getFirst("cont-yn")).isEqualTo("Y");
        assertThat(mapper.readTree(next.body())).isEqualTo(mapper.readTree(server.requests().get(1).body()));
        assertThat(time.instant()).isEqualTo(java.time.Instant.EPOCH.plusSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("영문 대문자가 포함된 6자리 종목코드 행을 정상 항목으로 변환한다")
    void getOrders_acceptsStockCode_alphanumericCode(boolean unfilled) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"" + field(unfilled)
                + "\":[{\"ord_no\":\"0000038\",\"stk_cd\":\"0001A0\",\"stk_nm\":\"테스트 ETN\"}]}", Duration.ZERO);
        // when
        Object page = query(unfilled, 1L, condition(null));
        // then
        if (page instanceof OrderQueryGateway.UnfilledPage unfilledPage) {
            assertThat(unfilledPage.items()).singleElement()
                    .satisfies(item -> assertThat(item.stockCode()).isEqualTo("0001A0"));
        } else {
            assertThat(((OrderQueryGateway.ExecutionPage) page).items()).singleElement()
                    .satisfies(item -> assertThat(item.stockCode()).isEqualTo("0001A0"));
        }
    }

    static Stream<Arguments> invalidRows() {
        return Stream.of(true, false).flatMap(unfilled -> Stream.of("{}", "[null]", "[1]", "[[]]",
                "[{\"ord_qty\":\"1.2\"}]", "[{\"ord_qty\":\"99999999999999999999\"}]",
                "[{\"ord_pric\":123}]", "[{\"ord_pric\":true}]", "[{\"ord_pric\":\"abc\"}]",
                "[{\"ord_pric\":\"1e3\"}]", "[{\"stk_cd\":\"A005930\"}]", "[{\"stk_cd\":\"005930_NX\"}]",
                "[{\"stk_cd\":\"0001a0\"}]", "[{\"stk_cd\":\"00010\"}]", "[{\"stk_cd\":\"0001-0\"}]",
                "[{\"ord_no\":\"12a\"}]", "[{\"stk_nm\":{}}]", "[{\"io_tp_nm\":123}]",
                "[{\"" + (unfilled ? "tm" : "ord_tm") + "\":\"256099\"}]",
                "[{\"" + (unfilled ? "cntr_tot_amt" : "cntr_pric") + "\":\"bad\"}]"
                ).map(rows -> Arguments.of(unfilled, rows)));
    }

    @ParameterizedTest
    @MethodSource("invalidRows")
    @DisplayName("잘못된 목록과 숫자 및 코드 표현을 임의 보정하지 않는다")
    void getOrders_rejectsConversion_malformedRows(boolean unfilled, String rows) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"" + field(unfilled) + "\":" + rows + "}", Duration.ZERO);
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> query(unfilled, 1L, condition(null)));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("다음 페이지 표시가 있는데 키가 없으면 오류를 반환한다")
    void getOrders_rejectsContinuation_missingKey(boolean unfilled) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0}", Map.of("cont-yn", "Y"));
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> query(unfilled, 1L, condition(null)));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("미연결 회원은 키움 호출 없이 거절한다")
    void getOrders_sendsNothing_missingConnection(boolean unfilled) {
        // given
        when(credentials.getMemberCredential(2L)).thenThrow(new KiwoomCredentialNotFoundException());
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> query(unfilled, 2L, condition(null)));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        assertThat(server.requests()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("회원별 자격증명과 토큰을 격리한다")
    void getOrders_isolatesTokens_twoMembers(boolean unfilled) {
        // given
        when(credentials.getMemberCredential(2L)).thenReturn(new KiwoomCredential("second-app", "second-secret"));
        enqueueToken("first-token");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        enqueueToken("second-token");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        // when
        query(unfilled, 1L, condition(null));
        query(unfilled, 2L, condition(null));
        // then
        assertThat(server.requests().get(1).headers().getFirst("Authorization")).isEqualTo("Bearer first-token");
        assertThat(server.requests().get(3).headers().getFirst("Authorization")).isEqualTo("Bearer second-token");
        verify(credentials, never()).getServiceCredential();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("조회 후 연결이 교체되면 이전 자격증명 결과를 반환하지 않는다")
    void getOrders_rejectsResult_connectionReplaced(boolean unfilled) {
        // given
        var current = new AtomicBoolean(true);
        var scoped = new KiwoomCredential("app", "secret", new KiwoomCredential.MemberScope(1, 1), current::get);
        when(credentials.getMemberCredential(1L)).thenReturn(scoped);
        var api = mock(KiwoomAccountApi.class);
        var page = new com.trade101.infra.kiwoom.client.KiwoomPage(mapper.readTree("{}"), Optional.empty());
        when(api.getUnfilled(any(), any(), any(), any())).thenAnswer(call -> { current.set(false); return page; });
        when(api.getExecutions(any(), any(), any(), any())).thenAnswer(call -> { current.set(false); return page; });
        var adapter = new KiwoomOrderQueryAdapter(credentials, api);
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> {
            if (unfilled) {
                adapter.getUnfilled(1L, condition(null));
            } else {
                adapter.getExecutions(1L, condition(null));
            }
        });
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
    }

    static Stream<Arguments> errors() {
        return Stream.of(true, false).flatMap(unfilled -> Stream.of(
                Arguments.of(8001, ErrorCode.KIWOOM_CREDENTIAL_INVALID),
                Arguments.of(8050, ErrorCode.KIWOOM_IP_UNREGISTERED),
                Arguments.of(1700, ErrorCode.KIWOOM_RATE_LIMIT),
                Arguments.of(1902, ErrorCode.INVALID_INPUT),
                Arguments.of(9999, ErrorCode.KIWOOM_UPSTREAM_ERROR))
                .map(args -> Arguments.of(unfilled, args.get()[0], args.get()[1])));
    }

    @ParameterizedTest
    @MethodSource("errors")
    @DisplayName("키움 거절을 기존 서비스 오류로 전달한다")
    void getOrders_mapsError_upstreamRejects(boolean unfilled, int code, ErrorCode expected) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":" + code + ",\"return_msg\":\"sensitive\"}", Duration.ZERO);
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> query(unfilled, 1L, condition(null)));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(expected);
        assertThat(failure.getMessage()).doesNotContain("sensitive");
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true", "false,true"})
    @DisplayName("토큰 무효 시 한 번만 재발급하고 같은 페이지와 필터를 재요청한다")
    void getOrders_retriesOnce_invalidToken(boolean unfilled, boolean failAgain) {
        // given
        enqueueToken("old-token");
        server.enqueue(200, "{\"return_code\":8005}", Duration.ZERO);
        enqueueToken("new-token");
        server.enqueue(200, "{\"return_code\":" + (failAgain ? 8005 : 0) + "}", Duration.ZERO);
        // when
        if (failAgain) {
            assertThatThrownBy(() -> query(unfilled, 1L, condition("next"))).isInstanceOf(BusinessException.class);
        } else {
            query(unfilled, 1L, condition("next"));
        }
        // then
        assertThat(server.requests()).hasSize(4);
        var first = server.requests().get(1);
        var retry = server.requests().get(3);
        assertThat(retry.headers().getFirst("Authorization")).isEqualTo("Bearer new-token");
        assertThat(retry.headers().getFirst("next-key")).isEqualTo("next");
        assertThat(retry.headers().getFirst("cont-yn")).isEqualTo("Y");
        assertThat(retry.body()).isEqualTo(first.body());
        assertThat(time.instant()).isEqualTo(java.time.Instant.EPOCH.plusSeconds(1));
    }

    private OrderQueryCondition condition(String cursor) {
        return new OrderQueryCondition("005930", OrderSideFilter.BUY, Optional.ofNullable(cursor));
    }

    private String field(boolean unfilled) {
        return unfilled ? "oso" : "cntr";
    }

    private Object query(boolean unfilled, long memberId, OrderQueryCondition condition) {
        return unfilled ? gateway.getUnfilled(memberId, condition) : gateway.getExecutions(memberId, condition);
    }

    private String cursor(Object page) {
        return page instanceof OrderQueryGateway.UnfilledPage unfilled ? unfilled.nextCursor()
                : ((OrderQueryGateway.ExecutionPage) page).nextCursor();
    }
}
