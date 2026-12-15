package com.trade101.domain.order.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.entity.OrderLog;
import com.trade101.domain.order.entity.OrderLog.Status;
import com.trade101.domain.order.gateway.OrderGateway;
import com.trade101.domain.order.gateway.OrderGateway.*;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class OrderPlacementServiceTest {
    final OrderGateway gateway = mock(OrderGateway.class);
    final OrderLogService logs = mock(OrderLogService.class);
    final MemberSessionService sessions = mock(MemberSessionService.class);
    final OrderPlacementService service = new OrderPlacementService(gateway, logs, sessions);
    final JsonMapper json = JsonMapper.builder().build();
    final Identity identity = new Identity(7, 1, "session");
    final String key = UUID.randomUUID().toString();
    final String body = "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":50000}";

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "null", "[]",
            "{\"stockCode\":5930,\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":1}",
            "{\"stockCode\":\"A005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"price\":null}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"price\":0}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":0,\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1.5,\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":\"1\",\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1000000000000,\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"IOC\",\"quantity\":1,\"price\":1}"})
    @DisplayName("잘못된 주문 입력은 로그와 외부 호출 전에 거절한다")
    void place_rejectsBeforeLog_invalidInput(String input) {
        // given
        var request = json.readTree(input);
        // when
        var failure = catchThrowable(() -> service.place(identity, key, "request", "BUY", request));
        // then
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        verifyNoInteractions(logs, gateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "1-1-1-1-1"})
    @DisplayName("잘못된 멱등성 키는 로그 생성 전에 거절한다")
    void place_rejectsBeforeLog_invalidKey(String invalidKey) {
        // given
        var request = json.readTree(body);
        // when
        var failure = catchThrowable(() -> service.place(identity, invalidKey, "request", "BUY", request));
        // then
        assertThat(failure).isInstanceOf(BusinessException.class);
        verifyNoInteractions(logs, gateway);
    }

    @Test
    @DisplayName("접수 확인 뒤 저장만 실패하면 결과 미확인으로 치환하지 않는다")
    void place_propagatesStorageFailure_acceptedResponse() {
        // given
        var attempt = new OrderLog(1, 7, "request", key, body, null, Status.PROCESSING, null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), eq("request"), any())).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(eq(7L), any())).thenReturn(new Accepted("0001"));
        var storageFailure = new org.springframework.dao.DataAccessResourceFailureException("storage unavailable");
        when(logs.complete(attempt, new Accepted("0001"))).thenThrow(storageFailure);
        // when
        var failure = catchThrowable(() -> service.place(identity, key, "request", "BUY", json.readTree(body)));
        // then
        assertThat(failure).isSameAs(storageFailure);
        verify(logs).complete(attempt, new Accepted("0001"));
        verify(gateway).placeOrder(eq(7L), any());
        verifyNoMoreInteractions(gateway);
    }
}
