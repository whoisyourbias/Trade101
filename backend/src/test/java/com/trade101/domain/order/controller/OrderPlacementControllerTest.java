package com.trade101.domain.order.controller;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.entity.OrderLog;
import com.trade101.domain.order.entity.OrderLog.Status;
import com.trade101.domain.order.filter.OrderRequestIdFilter;
import com.trade101.domain.order.gateway.OrderGateway;
import com.trade101.domain.order.service.OrderLogService;
import com.trade101.domain.order.service.OrderPlacementService;
import com.trade101.global.config.SecurityConfig;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderPlacementController.class)
@Import({SecurityConfig.class, OrderPlacementService.class, OrderRequestIdFilter.class,
        OrderPlacementControllerTest.SecurityTestConfig.class})
class OrderPlacementControllerTest {
    @org.springframework.boot.test.context.TestConfiguration
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class SecurityTestConfig {}
    @Autowired MockMvc mvc;
    @MockitoBean MemberSessionService sessions;
    @MockitoBean OrderLogService logs;
    @MockitoBean OrderGateway gateway;
    final Identity identity = new Identity(7, 1, "session");
    final String body = "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1}";

    @ParameterizedTest
    @ValueSource(strings = {"buy", "sell"})
    @DisplayName("매수·매도는 세션과 CSRF 인증이 필요하다")
    void place_rejectsRequest_missingAuthenticationOrCsrf(String action) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        // when
        var anonymous = mvc.perform(post("/api/me/orders/" + action).contentType("application/json").content(body));
        var noCsrf = mvc.perform(post("/api/me/orders/" + action).with(authentication(auth))
                .contentType("application/json").content(body));
        // then
        anonymous.andExpect(status().isUnauthorized());
        noCsrf.andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));
        verifyNoInteractions(logs, gateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"buy", "sell"})
    @DisplayName("만료·철회된 세션의 주문은 요청 진입 시 거절한다")
    void place_rejectsBeforeLog_sessionNoLongerCurrent(String action) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(false);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        // when
        var result = mvc.perform(post("/api/me/orders/" + action).with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType("application/json").content(body));
        // then
        result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        verifyNoInteractions(logs, gateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"buy", "sell"})
    @DisplayName("인증 후 세션이 무효화되어도 진행 중인 주문은 완료하고 다음 요청부터 거절한다")
    void place_completesCurrentRequest_sessionRevokedAfterAuthentication(String action) throws Exception {
        // given
        var current = new AtomicBoolean(true);
        when(sessions.touch(identity)).thenAnswer(call -> current.get());
        doAnswer(call -> {
            if (!current.get()) {
                throw new BusinessException(ErrorCode.AUTH_REQUIRED);
            }
            return null;
        }).when(sessions).requireCurrent(identity);
        String key = UUID.randomUUID().toString();
        String requestId = UUID.randomUUID().toString();
        var command = new OrderGateway.Command(action.toUpperCase(), "005930", "MARKET", 1, null);
        var attempt = new OrderLog(1, 7, requestId, key, "{}", null, Status.PROCESSING,
                null, Instant.EPOCH, Instant.EPOCH);
        var accepted = new OrderGateway.Accepted("0000123");
        var completed = new OrderLog(1, 7, requestId, key, "{}", accepted.orderNumber(), Status.ACCEPTED,
                null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), eq(command))).thenAnswer(call -> {
            current.set(false);
            return new OrderLogService.Claim(attempt, true);
        });
        when(gateway.placeOrder(7L, command)).thenReturn(accepted);
        when(logs.complete(attempt, accepted)).thenReturn(completed);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        // when
        var first = mvc.perform(post("/api/me/orders/" + action).with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(body));
        var nextAuth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        var next = mvc.perform(post("/api/me/orders/" + action).with(authentication(nextAuth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(body));
        // then
        first.andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.orderNumber").value("0000123"));
        next.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        verify(logs).acquire(eq(7L), eq(key), anyString(), eq(command));
        verify(logs).complete(attempt, accepted);
        verify(gateway).placeOrder(7L, command);
        verifyNoMoreInteractions(logs, gateway);
    }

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
            "{\"stockCode\":\"005930\",\"orderType\":\"IOC\",\"quantity\":1,\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1.0,\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":\"1\"}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":1.0}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":true,\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":null}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":0}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":1000000000000}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":9223372036854775808,\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":9223372036854775808}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"quantity\":2}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"quantity\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"ignored\":{\"a\":1,\"a\":2}}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"ignored\":[{\"a\":1,\"a\":2}]}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"ignored\":1,\"ignored\":2}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"stockCode\":\"000660\"}",
            "{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1,\"orderType\":\"LIMIT\",\"price\":1}",
            "{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":1,\"price\":2}"})
    @DisplayName("잘못된 주문 JSON은 로그와 외부 호출 전에 거절한다")
    void place_rejectsInput_invalidJson(String input) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        for (String action : new String[] {"buy", "sell"}) {
            // when
            var result = mvc.perform(post("/api/me/orders/" + action)
                    .with(authentication(auth)).with(csrf())
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .contentType("application/json").content(input));
            // then
            result.andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        }
        verifyNoInteractions(logs, gateway);
    }

    @Test
    @DisplayName("멱등성 키가 누락되면 입력 오류이며 주문 로그를 만들지 않는다")
    void place_rejectsInput_missingKey() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        // when
        var result = mvc.perform(post("/api/me/orders/buy").with(authentication(auth)).with(csrf())
                .contentType("application/json").content(body));
        // then
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        verifyNoInteractions(logs, gateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"buy", "sell"})
    @DisplayName("같은 키의 접수 결과를 반환하고 서버 요청 ID와 회원 식별자를 서비스에 전달한다")
    void place_returnsStoredResult_authenticatedRequest(String action) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        String key = UUID.randomUUID().toString();
        var row = new OrderLog(1, 7, UUID.randomUUID().toString(), key, "{}", "0000123", Status.ACCEPTED,
                null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), any())).thenReturn(new OrderLogService.Claim(row, false));
        // when
        var result = mvc.perform(post("/api/me/orders/" + action).with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(body));
        // then
        var response = result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.orderNumber").value("0000123"))
                .andExpect(jsonPath("$.data.status").value("ACCEPTED")).andReturn().getResponse();
        assertThat(UUID.fromString(response.getHeader("X-Request-Id"))).isNotNull();
        verify(logs).acquire(eq(7L), eq(key), eq(response.getHeader("X-Request-Id")),
                eq(new OrderGateway.Command(action.toUpperCase(), "005930", "MARKET", 1, null)));
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"buy", "sell"})
    @DisplayName("지정가 상한과 중첩 객체의 독립된 키를 허용하고 DTO 값으로 주문을 구성한다")
    void place_returnsStoredResult_validLimitAndIgnoredFields(String action) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        String key = UUID.randomUUID().toString();
        String input = """
                {"stockCode":"005930","orderType":"LIMIT","quantity":999999999999,"price":999999999999,
                 "left":{"a":1},"right":{"a":2},"items":[{"a":1},{"a":2}]}
                """;
        var row = new OrderLog(1, 7, UUID.randomUUID().toString(), key, "{}", "0000123", Status.ACCEPTED,
                null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), any())).thenReturn(new OrderLogService.Claim(row, false));
        // when
        var result = mvc.perform(post("/api/me/orders/" + action).with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(input));
        // then
        result.andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ACCEPTED"));
        verify(logs).acquire(eq(7L), eq(key), anyString(),
                eq(new OrderGateway.Command(action.toUpperCase(), "005930", "LIMIT", 999999999999L, 999999999999L)));
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("키움 접수 후 결과와 미확인 저장이 모두 실패해도 HTTP 502로 안내한다")
    void place_returnsBadGateway_resultPersistenceFails() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        String key = UUID.randomUUID().toString();
        var row = new OrderLog(1, 7, UUID.randomUUID().toString(), key, "{}", null, Status.PROCESSING,
                null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), any())).thenReturn(new OrderLogService.Claim(row, true));
        when(gateway.placeOrder(eq(7L), any())).thenReturn(new OrderGateway.Accepted("0000123"));
        when(logs.complete(eq(row), any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("unavailable"));
        // when
        var result = mvc.perform(post("/api/me/orders/buy").with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(body));
        // then
        result.andExpect(status().isBadGateway()).andExpect(jsonPath("$.error.code").value("ORDER_RESULT_UNKNOWN"))
                .andExpect(jsonPath("$.error.message").value("주문 결과를 확인하지 못했습니다. 주문이 접수되었을 수 있으니 주문 내역을 확인해 주세요."));
        verify(logs, times(2)).complete(eq(row), any());
        verify(gateway).placeOrder(eq(7L), any());
        verifyNoMoreInteractions(gateway);
    }

}
