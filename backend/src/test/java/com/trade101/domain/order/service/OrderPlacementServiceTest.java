package com.trade101.domain.order.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.AmendOrderRequest;
import com.trade101.domain.order.dto.CancelOrderRequest;
import com.trade101.domain.order.dto.PlaceOrderRequest;
import com.trade101.domain.order.entity.OrderLog;
import com.trade101.domain.order.entity.OrderLog.Status;
import com.trade101.domain.order.gateway.OrderGateway;
import com.trade101.domain.order.gateway.OrderGateway.*;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class OrderPlacementServiceTest {
    final OrderGateway gateway = mock(OrderGateway.class);
    final OrderLogService logs = mock(OrderLogService.class);
    final OrderPlacementService service = new OrderPlacementService(gateway, logs);
    final PlaceOrderRequest validRequest = new PlaceOrderRequest("005930", "LIMIT", 1L, 50000L);
    final Identity identity = new Identity(7, 1, "session");
    final String key = UUID.randomUUID().toString();
    final String body = "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":50000}";

    static java.util.stream.Stream<PlaceOrderRequest> invalidRequests() {
        return java.util.stream.Stream.of(
                null,
                new PlaceOrderRequest(null, "LIMIT", 1L, 1L),
                new PlaceOrderRequest("A005930", "LIMIT", 1L, 1L),
                new PlaceOrderRequest("0015g0", "LIMIT", 1L, 1L),
                new PlaceOrderRequest("00593", "LIMIT", 1L, 1L),
                new PlaceOrderRequest("00-930", "LIMIT", 1L, 1L),
                new PlaceOrderRequest("005930", null, 1L, 1L),
                new PlaceOrderRequest("005930", "IOC", 1L, 1L),
                new PlaceOrderRequest("005930", "MARKET", 1L, 0L),
                new PlaceOrderRequest("005930", "LIMIT", 1L, null),
                new PlaceOrderRequest("005930", "LIMIT", null, 1L),
                new PlaceOrderRequest("005930", "LIMIT", 0L, 1L),
                new PlaceOrderRequest("005930", "LIMIT", 1000000000000L, 1L),
                new PlaceOrderRequest("005930", "LIMIT", 1L, 1000000000000L));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    @DisplayName("잘못된 주문 DTO는 로그와 외부 호출 전에 거절한다")
    void buy_rejectsBeforeLog_invalidInput(PlaceOrderRequest request) {
        // given
        ErrorCode expectedError = ErrorCode.INVALID_INPUT;
        // when
        var failure = catchThrowable(() -> service.buy(identity, key, "request", request));
        // then
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(expectedError));
        verifyNoInteractions(logs, gateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "1-1-1-1-1"})
    @DisplayName("잘못된 멱등성 키는 로그 생성 전에 거절한다")
    void buy_rejectsBeforeLog_invalidKey(String invalidKey) {
        // given
        var request = validRequest;
        // when
        var failure = catchThrowable(() -> service.buy(identity, invalidKey, "request", request));
        // then
        assertThat(failure).isInstanceOf(BusinessException.class);
        verifyNoInteractions(logs, gateway);
    }

    @ParameterizedTest
    @CsvSource({"BUY,005930", "SELL,005930", "BUY,0015G0", "SELL,0015G0"})
    @DisplayName("매수·매도 진입점은 해당 방향과 종목코드 원문으로 주문을 전송하고 접수 결과를 반환한다")
    void buyAndSell_returnsAccepted_validOrder(String action, String stockCode, CapturedOutput output) {
        // given
        var request = new PlaceOrderRequest(stockCode, "LIMIT", 1L, 50000L);
        var command = new Command(action, stockCode, "LIMIT", 1, 50000L);
        var attempt = attempt();
        var accepted = new Accepted("0000123");
        var completed = new OrderLog(1, 7, "request", key, body, accepted.orderNumber(),
                Status.ACCEPTED, null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(7L, key, "request", command)).thenReturn(new OrderLogService.Claim(attempt, true),
                new OrderLogService.Claim(completed, false));
        when(gateway.placeOrder(7L, command)).thenAnswer(invocation -> {
            assertThat(MDC.get("orderRequestId")).isEqualTo("request");
            return accepted;
        });
        when(logs.complete(attempt, accepted)).thenReturn(completed);

        // when
        var response = "BUY".equals(action)
                ? service.buy(identity, key, "request", request)
                : service.sell(identity, key, "request", request);
        var replay = "BUY".equals(action)
                ? service.buy(identity, key, "request", request)
                : service.sell(identity, key, "request", request);

        // then
        assertThat(response.orderNumber()).isEqualTo("0000123");
        assertThat(response.status()).isEqualTo("ACCEPTED");
        assertThat(replay).isEqualTo(response);
        assertThat(output.getAll()).containsOnlyOnce("주문 접수 성공 requestId=request orderLogId=1 action="
                + action + " stockCode=" + stockCode + " orderNumber=0000123");
        assertThat(output.getAll()).containsPattern("(?m)INFO .*주문 접수 성공");
        assertThat(MDC.get("orderRequestId")).isNull();
        verify(gateway).placeOrder(7L, command);
        verifyNoMoreInteractions(gateway);
    }

    @ParameterizedTest
    @CsvSource({"AMEND,005930", "CANCEL,005930", "AMEND,0001A0", "CANCEL,0001A0"})
    @DisplayName("정정·취소 진입점은 영문 대문자가 포함된 종목코드도 원문 그대로 전송한다")
    void amendAndCancel_returnsAccepted_alphanumericStockCode(String action, String stockCode) {
        // given
        Long price = "AMEND".equals(action) ? 70500L : null;
        var command = new Command(action, stockCode, null, 0, price, "0000140");
        var attempt = attempt();
        var accepted = new Accepted("0000141");
        var completed = new OrderLog(1, 7, "request", key, body, accepted.orderNumber(),
                Status.ACCEPTED, null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(7L, key, "request", command)).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(7L, command)).thenReturn(accepted);
        when(logs.complete(attempt, accepted)).thenReturn(completed);

        // when
        var response = "AMEND".equals(action)
                ? service.amend(identity, key, "request", "0000140", new AmendOrderRequest(stockCode, 0L, price))
                : service.cancel(identity, key, "request", "0000140", new CancelOrderRequest(stockCode, 0L));

        // then
        assertThat(response.orderNumber()).isEqualTo("0000141");
        verify(gateway).placeOrder(7L, command);
    }

    @ParameterizedTest
    @CsvSource({"AMEND,0001a0", "CANCEL,0001a0", "AMEND,00010", "CANCEL,00010", "AMEND,0001-0", "CANCEL,0001-0",
            "AMEND,A005930", "CANCEL,A005930"})
    @DisplayName("정정·취소의 잘못된 종목코드는 로그와 외부 호출 전에 거절한다")
    void amendAndCancel_rejectsBeforeLog_invalidStockCode(String action, String stockCode) {
        // given
        ErrorCode expectedError = ErrorCode.INVALID_INPUT;
        // when
        var failure = catchThrowable(() -> {
            if ("AMEND".equals(action)) {
                service.amend(identity, key, "request", "0000140", new AmendOrderRequest(stockCode, 0L, 70500L));
            } else {
                service.cancel(identity, key, "request", "0000140", new CancelOrderRequest(stockCode, 0L));
            }
        });
        // then
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(expectedError));
        verifyNoInteractions(logs, gateway);
    }

    static java.util.stream.Stream<Result> receivedResults() {
        return java.util.stream.Stream.of(new Accepted("0001"), new Rejected(ErrorCode.ORDER_REJECTED), new Unknown());
    }

    @ParameterizedTest
    @MethodSource("receivedResults")
    @DisplayName("키움 처리 후 저장 실패는 미확인 기록을 한 번 시도하고 502 오류를 반환한다")
    void buy_returnsUnknown_resultStorageFailure(Result result, CapturedOutput output) {
        // given
        var attempt = attempt();
        when(logs.acquire(eq(7L), eq(key), eq("request"), any())).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(eq(7L), any())).thenReturn(result);
        when(logs.complete(eq(attempt), any()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("storage unavailable"))
                .thenReturn(attempt);
        // when
        var failure = catchThrowable(() -> service.buy(identity, key, "request", validRequest));
        // then
        assertUnknown(failure);
        assertThat(output.getAll()).containsPattern("(?m)ERROR .*주문 결과 저장 오류")
                .contains("requestId=request", "주문 결과 미확인", "DataAccessResourceFailureException")
                .doesNotContain("주문 접수 성공");
        var order = inOrder(logs);
        order.verify(logs).acquire(eq(7L), eq(key), eq("request"), any());
        if (result instanceof Unknown) {
            order.verify(logs, times(2)).complete(attempt, result);
        } else {
            order.verify(logs).complete(attempt, result);
            order.verify(logs).complete(attempt, new Unknown());
        }
        order.verifyNoMoreInteractions();
        verify(gateway).placeOrder(eq(7L), any());
        verifyNoMoreInteractions(gateway);
    }

    @Test
    @DisplayName("결과 커밋과 미확인 추가 저장이 모두 실패해도 502 오류를 반환하고 반복하지 않는다")
    void buy_returnsUnknown_bothPersistenceAttemptsFail(CapturedOutput output) {
        // given
        var attempt = attempt();
        when(logs.acquire(eq(7L), eq(key), eq("request"), any())).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(eq(7L), any())).thenReturn(new Accepted("0001"));
        when(logs.complete(eq(attempt), any()))
                .thenThrow(new org.springframework.transaction.TransactionSystemException("commit failure"))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("database unavailable"));
        // when
        var failure = catchThrowable(() -> service.buy(identity, key, "request", validRequest));
        // then
        assertUnknown(failure);
        assertThat(output.getAll()).contains("주문 결과 저장 오류", "주문 결과 미확인 추가 저장 오류")
                .doesNotContain("주문 접수 성공");
        verify(logs, times(2)).complete(eq(attempt), any());
        verify(gateway).placeOrder(eq(7L), any());
        verifyNoMoreInteractions(gateway);
    }

    @Test
    @DisplayName("주문 미전송 결과의 저장 실패는 기존 오류를 유지하고 미확인으로 바꾸지 않는다")
    void buy_propagatesStorageFailure_notSent(CapturedOutput output) {
        // given
        var attempt = attempt();
        when(logs.acquire(eq(7L), eq(key), eq("request"), any())).thenReturn(new OrderLogService.Claim(attempt, true));
        var result = new NotSent(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        when(gateway.placeOrder(eq(7L), any())).thenReturn(result);
        var storageFailure = new org.springframework.dao.DataAccessResourceFailureException("storage unavailable");
        when(logs.complete(attempt, result)).thenThrow(storageFailure);
        // when
        var failure = catchThrowable(() -> service.buy(identity, key, "request", validRequest));
        // then
        assertThat(failure).isSameAs(storageFailure);
        assertThat(output.getAll()).containsPattern("(?m)ERROR .*주문 결과 저장 오류").contains("gatewayResult=NotSent");
        verify(logs).complete(attempt, result);
        verify(logs, never()).complete(attempt, new Unknown());
    }

    @Test
    @DisplayName("최초 로그 생성 실패는 기존 오류를 유지하고 주문을 실행하지 않는다")
    void buy_propagatesStorageFailure_initialLog(CapturedOutput output) {
        // given
        var storageFailure = new org.springframework.dao.DataAccessResourceFailureException("storage unavailable");
        when(logs.acquire(eq(7L), eq(key), eq("request"), any())).thenThrow(storageFailure);
        // when
        var failure = catchThrowable(() -> service.buy(identity, key, "request", validRequest));
        // then
        assertThat(failure).isSameAs(storageFailure);
        assertThat(output.getAll()).containsPattern("(?m)ERROR .*주문 최초 기록 저장 오류");
        verifyNoInteractions(gateway);
        verify(logs, never()).complete(any(), any());
    }

    @ParameterizedTest
    @CsvSource({"REJECTED,ORDER_REJECTED,WARN,주문 접수 실패", "NOT_SENT,KIWOOM_RATE_LIMIT,ERROR,주문 미전송",
            "UNKNOWN,ORDER_RESULT_UNKNOWN,ERROR,주문 결과 미확인"})
    @DisplayName("주문 실패 상태에 맞는 로그 레벨과 오류 메시지를 기록한다")
    void sell_logsError_completedFailure(Status status, ErrorCode error, String level, String message, CapturedOutput output) {
        // given
        var attempt = attempt();
        Result result = switch (status) {
            case REJECTED -> new Rejected(error);
            case NOT_SENT -> new NotSent(error);
            default -> new Unknown();
        };
        var completed = new OrderLog(1, 7, "request", key, body, null, status, error, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), eq("request"), any())).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(eq(7L), any())).thenReturn(result);
        when(logs.complete(attempt, result)).thenReturn(completed);

        // when
        var failure = catchThrowable(() -> service.sell(identity, key, "request", validRequest));

        // then
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(error));
        assertThat(output.getAll()).containsPattern("(?m)" + level + " .*" + message)
                .contains("requestId=request orderLogId=1 action=SELL stockCode=005930 errorCode=" + error,
                        error.getMessage()).doesNotContain("주문 접수 성공");
    }

    @Test
    @DisplayName("예상하지 못한 게이트웨이 예외는 결과 미확인 오류로 기록한다")
    void buy_logsUnknown_gatewayException(CapturedOutput output) {
        // given
        var attempt = attempt();
        var completed = new OrderLog(1, 7, "request", key, body, null, Status.UNKNOWN, ErrorCode.ORDER_RESULT_UNKNOWN,
                Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), eq("request"), any())).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(eq(7L), any())).thenThrow(new IllegalStateException("private diagnostic"));
        when(logs.complete(attempt, new Unknown())).thenReturn(completed);

        // when
        var failure = catchThrowable(() -> service.buy(identity, key, "request", validRequest));

        // then
        assertUnknown(failure);
        assertThat(output.getAll()).containsPattern("(?m)ERROR .*주문 게이트웨이 오류")
                .contains("IllegalStateException", "주문 결과 미확인").doesNotContain("private diagnostic");
        assertThat(MDC.get("orderRequestId")).isNull();
    }

    private OrderLog attempt() {
        return new OrderLog(1, 7, "request", key, body, null, Status.PROCESSING, null, Instant.EPOCH, Instant.EPOCH);
    }

    private void assertUnknown(Throwable failure) {
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class, error -> {
            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ORDER_RESULT_UNKNOWN);
            assertThat(error.getErrorCode().getStatus().value()).isEqualTo(502);
        });
    }
}
