package com.trade101.domain.order.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.OrderQueryRequest;
import com.trade101.domain.order.gateway.*;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OrderQueryServiceTest {
    final OrderQueryGateway gateway = mock(OrderQueryGateway.class);
    final MemberSessionService sessions = mock(MemberSessionService.class);
    final OrderQueryService service = new OrderQueryService(gateway, sessions);
    final Identity identity = new Identity(12, 1, "session");

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("방향 생략과 ALL을 같은 조건으로 처리하고 커서 원문을 보존한다")
    void getOrders_preservesCondition_defaultAndExplicitAll(boolean unfilled) {
        // given
        var condition = new OrderQueryCondition(null, OrderSideFilter.ALL, Optional.of("a+b/=="));
        when(gateway.getUnfilled(12L, condition)).thenReturn(new OrderQueryGateway.UnfilledPage(List.of(), "next"));
        when(gateway.getExecutions(12L, condition)).thenReturn(new OrderQueryGateway.ExecutionPage(List.of(), "next"));
        // when
        for (String side : new String[]{null, "ALL"}) {
            var request = new OrderQueryRequest(null, side, "a+b/==");
            if (unfilled) {
                assertThat(service.getUnfilled(identity, request).hasMore()).isTrue();
            } else {
                assertThat(service.getExecutions(identity, request).hasMore()).isTrue();
            }
        }
        // then
        verify(sessions, times(4)).requireCurrent(identity);
        if (unfilled) {
            verify(gateway, times(2)).getUnfilled(12L, condition);
        } else {
            verify(gateway, times(2)).getExecutions(12L, condition);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("잘못된 필터와 커서를 외부 조회 전에 거절한다")
    void getOrders_rejectsInput_invalidConditions(boolean unfilled) {
        // given
        var requests = new java.util.ArrayList<OrderQueryRequest>();
        for (String stock : List.of("", " ", "12345", "1234567", "A005930", "005930_NX", "12345a", "0001a0",
                "00010", "0001-0")) {
            requests.add(new OrderQueryRequest(stock, null, null));
        }
        for (String side : List.of("", " ", "buy", "UNKNOWN")) {
            requests.add(new OrderQueryRequest(null, side, null));
        }
        for (String cursor : List.of("", " ", "x".repeat(51), "a\r\nb", "a\u007fb")) {
            requests.add(new OrderQueryRequest(null, null, cursor));
        }
        // when
        for (var request : requests) {
            var failure = catchThrowableOfType(BusinessException.class, () -> query(unfilled, request));
            // then
            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        }
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("영문 대문자가 포함된 6자리 종목코드 필터를 그대로 조회 조건에 전달한다")
    void getOrders_acceptsStockCode_alphanumericFilter(boolean unfilled) {
        // given
        var condition = new OrderQueryCondition("0001A0", OrderSideFilter.ALL, Optional.empty());
        when(gateway.getUnfilled(12L, condition)).thenReturn(new OrderQueryGateway.UnfilledPage(List.of(), null));
        when(gateway.getExecutions(12L, condition)).thenReturn(new OrderQueryGateway.ExecutionPage(List.of(), null));
        // when
        query(unfilled, new OrderQueryRequest("0001A0", null, null));
        // then
        if (unfilled) {
            verify(gateway).getUnfilled(12L, condition);
        } else {
            verify(gateway).getExecutions(12L, condition);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("50자 커서를 허용하고 마지막 페이지를 반환한다")
    void getOrders_acceptsCursor_maximumLength(boolean unfilled) {
        // given
        String cursor = "x".repeat(50);
        var condition = new OrderQueryCondition("005930", OrderSideFilter.BUY, Optional.of(cursor));
        when(gateway.getUnfilled(12L, condition)).thenReturn(new OrderQueryGateway.UnfilledPage(List.of(), null));
        when(gateway.getExecutions(12L, condition)).thenReturn(new OrderQueryGateway.ExecutionPage(List.of(), null));
        // when
        var request = new OrderQueryRequest("005930", "BUY", cursor);
        // then
        if (unfilled) {
            assertThat(service.getUnfilled(identity, request).hasMore()).isFalse();
        } else {
            assertThat(service.getExecutions(identity, request).nextCursor()).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("조회 전 세션이 만료되면 외부 호출하지 않는다")
    void getOrders_rejectsBeforeQuery_sessionExpired(boolean unfilled) {
        // given
        doThrow(new BusinessException(ErrorCode.AUTH_REQUIRED)).when(sessions).requireCurrent(identity);
        // when
        var failure = catchThrowableOfType(BusinessException.class,
                () -> query(unfilled, new OrderQueryRequest(null, null, null)));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.AUTH_REQUIRED);
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("조회 중 세션이 무효화되면 결과를 반환하지 않는다")
    void getOrders_rejectsResult_sessionRevoked(boolean unfilled) {
        // given
        var condition = new OrderQueryCondition(null, OrderSideFilter.ALL, Optional.empty());
        when(gateway.getUnfilled(12L, condition)).thenReturn(new OrderQueryGateway.UnfilledPage(List.of(), null));
        when(gateway.getExecutions(12L, condition)).thenReturn(new OrderQueryGateway.ExecutionPage(List.of(), null));
        doNothing().doThrow(new BusinessException(ErrorCode.AUTH_REQUIRED)).when(sessions).requireCurrent(identity);
        // when
        var failure = catchThrowableOfType(BusinessException.class,
                () -> query(unfilled, new OrderQueryRequest(null, null, null)));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.AUTH_REQUIRED);
    }

    private Object query(boolean unfilled, OrderQueryRequest request) {
        return unfilled ? service.getUnfilled(identity, request) : service.getExecutions(identity, request);
    }
}
