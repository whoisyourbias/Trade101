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
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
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
            "{\"stockCode\":\"0015g0\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":1}",
            "{\"stockCode\":\"00593\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":1}",
            "{\"stockCode\":\"00-930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":1}",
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
                {"stockCode":"0015G0","orderType":"LIMIT","quantity":999999999999,"price":999999999999,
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
                eq(new OrderGateway.Command(action.toUpperCase(), "0015G0", "LIMIT", 999999999999L, 999999999999L)));
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @CsvSource({"buy,005930,1", "sell,005930,999999999999", "buy,0015G0,999999999999", "sell,0015G0,1"})
    @DisplayName("매수·매도 요청은 종목코드 원문과 수량·가격 경곗값을 게이트웨이에 전달한다")
    void place_passesOriginalCodeAndBounds_validOrder(String action, String stockCode, long amount) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        String key = UUID.randomUUID().toString();
        String input = """
                {"stockCode":"%s","orderType":"LIMIT","quantity":%d,"price":%d}
                """.formatted(stockCode, amount, amount);
        var command = new OrderGateway.Command(action.toUpperCase(), stockCode, "LIMIT", amount, amount);
        var attempt = new OrderLog(1, 7, "request", key, "{}", null, Status.PROCESSING,
                null, Instant.EPOCH, Instant.EPOCH);
        var accepted = new OrderGateway.Accepted("0000123");
        var completed = new OrderLog(1, 7, "request", key, "{}", accepted.orderNumber(), Status.ACCEPTED,
                null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), eq(command))).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(7L, command)).thenReturn(accepted);
        when(logs.complete(attempt, accepted)).thenReturn(completed);

        // when
        var result = mvc.perform(post("/api/me/orders/" + action).with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(input));

        // then
        result.andExpect(status().isOk()).andExpect(jsonPath("$.data.orderNumber").value("0000123"))
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));
        verify(gateway).placeOrder(7L, command);
        verifyNoMoreInteractions(gateway);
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


    @ParameterizedTest
    @ValueSource(strings = {"corrections", "cancellations"})
    @DisplayName("정정·취소는 세션과 CSRF가 필요하다")
    void changeOrder_rejectsRequest_missingAuthenticationOrCsrf(String route) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        String path = "/api/me/orders/0000140/" + route;
        // when
        var anonymous = mvc.perform(post(path));
        var missingCsrf = mvc.perform(post(path).with(authentication(auth)));
        // then
        anonymous.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        missingCsrf.andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));
        verifyNoInteractions(logs, gateway);
    }

    @ParameterizedTest
    @MethodSource("invalidChanges")
    @DisplayName("잘못된 정정·취소 입력은 로그 작성과 전송 전에 거절한다")
    void changeOrder_rejectsInput_invalidPathKeyOrBody(String target, String route, String input, String key)
            throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        var request = post("/api/me/orders/{target}/{route}", target, route)
                .with(authentication(auth)).with(csrf()).contentType("application/json").content(input);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        // when
        var result = mvc.perform(request);
        // then
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(header().exists("X-Request-Id")).andExpect(header().string("Cache-Control", "no-store"));
        verifyNoInteractions(logs, gateway);
    }


    @ParameterizedTest
    @ValueSource(strings = {"corrections", "cancellations"})
    @DisplayName("대상 주문번호 세그먼트가 없으면 정정·취소 경로에 매칭되지 않는다")
    void changeOrder_returnsNotFound_missingTargetSegment(String route) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        // when
        var result = mvc.perform(post("/api/me/orders/" + route).with(authentication(auth)).with(csrf()));
        // then
        result.andExpect(status().isNotFound());
        verifyNoInteractions(logs, gateway);
    }

    static Stream<Arguments> invalidChanges() {
        String key = "85aff0ef-d59c-4c3a-b13f-51cf3f01217c";
        String amend = "corrections";
        String cancel = "cancellations";
        String valid = """
                {"stockCode":"005930","quantity":0,"price":1}
                """;
        return Stream.of(
                Arguments.of("00000001", amend, valid, key),
                Arguments.of("１２", amend, valid, key),
                Arguments.of("0001", amend, valid, "1-1-1-1-1"),
                Arguments.of("0001", amend, valid, null),
                Arguments.of("0001", amend, "null", key),
                Arguments.of("0001", amend, "[]", key),
                Arguments.of("0001", amend, valid.replace("005930", "5930"), key),
                Arguments.of("0001", amend, valid.replace("\"005930\"", "5930"), key),
                Arguments.of("0001", amend, valid.replace("005930", "0001a0"), key),
                Arguments.of("0001", amend, valid.replace("005930", "00010"), key),
                Arguments.of("0001", amend, valid.replace("005930", "0001-0"), key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"0001a0\",\"quantity\":0}", key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"00010\",\"quantity\":0}", key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"0001-0\",\"quantity\":0}", key),
                Arguments.of("0001", amend, valid.replace("\"quantity\":0,", ""), key),
                Arguments.of("0001", amend, valid.replace(",\"price\":1", ""), key),
                Arguments.of("0001", amend, valid.replace("\"quantity\":0", "\"quantity\":0,\"quantity\":1"), key),
                Arguments.of("0001", amend, valid.replace("\"price\":1", "\"price\":1,\"orderType\":null"), key),
                Arguments.of("0001", amend, valid.replace("\"price\":1", "\"price\":0"), key),
                Arguments.of("0001", amend, valid.replace("\"price\":1", "\"price\":-1"), key),
                Arguments.of("0001", amend, valid.replace("\"price\":1", "\"price\":1000000000000"), key),
                Arguments.of("0001", amend, valid.replace("\"price\":1", "\"price\":null"), key),
                Arguments.of("0001", amend, valid.replace("\"price\":1", "\"price\":1.0"), key),
                Arguments.of("0001", amend, valid.replace("\"price\":1", "\"price\":1e0"), key),
                Arguments.of("0001", amend, valid.replace("\"price\":1", "\"price\":\"1\""), key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"005930\",\"quantity\":0,\"price\":null}", key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"005930\",\"quantity\":0,\"extra\":null}", key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"005930\",\"quantity\":null}", key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"005930\",\"quantity\":-1}", key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"005930\",\"quantity\":1000000000000}", key),
                Arguments.of("0001", cancel, "{\"stockCode\":\"005930\",\"quantity\":9223372036854775808}", key));
    }

    @ParameterizedTest
    @CsvSource({"corrections,AMEND", "cancellations,CANCEL"})
    @DisplayName("정정·취소는 선행 0과 수량을 보존하고 접수 주문번호를 응답한다")
    void changeOrder_returnsAccepted_validRequest(String route, String action) throws Exception {
        // given
        String key = "85aff0ef-d59c-4c3a-b13f-51cf3f01217c";
        boolean amend = action.equals("AMEND");
        long quantity = amend ? 0 : 999999999999L;
        String input = amend ? """
                {"stockCode":"005930","quantity":0,"price":999999999999}
                """ : """
                {"stockCode":"005930","quantity":999999999999}
                """;
        var command = new OrderGateway.Command(action, "005930", null, quantity,
                amend ? 999999999999L : null, "0000140");
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        var attempt = new OrderLog(1, 7, "initial", key, "{}", null, Status.PROCESSING,
                null, Instant.EPOCH, Instant.EPOCH);
        var accepted = new OrderGateway.Accepted("0000141");
        var completed = new OrderLog(1, 7, "initial", key, "{}", accepted.orderNumber(), Status.ACCEPTED,
                null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), eq(command))).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(7L, command)).thenReturn(accepted);
        when(logs.complete(attempt, accepted)).thenReturn(completed);
        // when
        var result = mvc.perform(post("/api/me/orders/0000140/" + route).with(authentication(auth)).with(csrf().asHeader())
                .header("Idempotency-Key", key.toUpperCase(Locale.ROOT)).contentType("application/json").content(input));
        // then
        var response = result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.orderNumber").value("0000141"))
                .andExpect(jsonPath("$.data.status").value("ACCEPTED")).andReturn().getResponse();
        verify(logs).acquire(7L, key, response.getHeader("X-Request-Id"), command);
        verify(gateway).placeOrder(7L, command);
    }

    @ParameterizedTest
    @CsvSource({
            "corrections,AMEND,ORDER_NOTHING_TO_CHANGE,정정·취소할 수량이 없습니다. 주문 내역을 확인해 주세요.",
            "cancellations,CANCEL,ORDER_NOTHING_TO_CHANGE,정정·취소할 수량이 없습니다. 주문 내역을 확인해 주세요.",
            "corrections,AMEND,ORDER_CHANGE_QUANTITY_EXCEEDED,정정·취소 가능 수량을 초과했습니다. 남은 수량을 확인해 주세요.",
            "cancellations,CANCEL,ORDER_CHANGE_QUANTITY_EXCEEDED,정정·취소 가능 수량을 초과했습니다. 남은 수량을 확인해 주세요."})
    @DisplayName("정정·취소의 사유별 거절은 422 공통 실패 응답으로 코드와 문구를 반환한다")
    void changeOrder_returnsUnprocessable_reasonRejection(String route, String action, ErrorCode rejection, String message)
            throws Exception {
        // given
        String key = "85aff0ef-d59c-4c3a-b13f-51cf3f01217c";
        boolean amend = action.equals("AMEND");
        String input = amend ? """
                {"stockCode":"005930","quantity":2,"price":70500}
                """ : """
                {"stockCode":"005930","quantity":2}
                """;
        var command = new OrderGateway.Command(action, "005930", null, 2, amend ? 70500L : null, "0000140");
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        var attempt = new OrderLog(1, 7, "initial", key, "{}", null, Status.PROCESSING,
                null, Instant.EPOCH, Instant.EPOCH);
        var rejected = new OrderGateway.Rejected(rejection);
        var completed = new OrderLog(1, 7, "initial", key, "{}", null, Status.REJECTED,
                rejection, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), eq(command))).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(7L, command)).thenReturn(rejected);
        when(logs.complete(attempt, rejected)).thenReturn(completed);
        // when
        var result = mvc.perform(post("/api/me/orders/0000140/" + route).with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(input));
        // then
        result.andExpect(status().is(422))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.error.code").value(rejection.name()))
                .andExpect(jsonPath("$.error.message").value(message));
    }

    @ParameterizedTest
    @ValueSource(strings = {"buy", "sell"})
    @DisplayName("장 운영 시간 외 거절은 422 공통 실패 응답으로 장 마감 코드와 문구를 반환한다")
    void place_returnsUnprocessable_marketClosed(String action) throws Exception {
        // given
        String key = "1d1b6a3c-7c55-4d4b-9a0e-3a8f9d2b6c11";
        var command = new OrderGateway.Command(action.toUpperCase(), "005930", "MARKET", 1, null);
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        var attempt = new OrderLog(1, 7, "initial", key, "{}", null, Status.PROCESSING,
                null, Instant.EPOCH, Instant.EPOCH);
        var rejected = new OrderGateway.Rejected(ErrorCode.ORDER_MARKET_CLOSED);
        var completed = new OrderLog(1, 7, "initial", key, "{}", null, Status.REJECTED,
                ErrorCode.ORDER_MARKET_CLOSED, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), eq(command))).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(7L, command)).thenReturn(rejected);
        when(logs.complete(attempt, rejected)).thenReturn(completed);
        // when
        var result = mvc.perform(post("/api/me/orders/" + action).with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(body));
        // then
        result.andExpect(status().is(422))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.error.code").value("ORDER_MARKET_CLOSED"))
                .andExpect(jsonPath("$.error.message").value("장 운영 시간이 아니어서 주문할 수 없습니다. 장 운영 시간에 다시 주문해 주세요."));
    }

    @ParameterizedTest
    @CsvSource({"corrections,AMEND", "cancellations,CANCEL"})
    @DisplayName("정정·취소는 영문 대문자가 포함된 종목코드를 접수 경로로 전달한다")
    void changeOrder_returnsAccepted_alphanumericStockCode(String route, String action) throws Exception {
        // given
        String key = "85aff0ef-d59c-4c3a-b13f-51cf3f01217c";
        boolean amend = action.equals("AMEND");
        String input = amend ? """
                {"stockCode":"0001A0","quantity":0,"price":70500}
                """ : """
                {"stockCode":"0001A0","quantity":0}
                """;
        var command = new OrderGateway.Command(action, "0001A0", null, 0, amend ? 70500L : null, "0000140");
        when(sessions.touch(identity)).thenReturn(true);
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        var attempt = new OrderLog(1, 7, "initial", key, "{}", null, Status.PROCESSING,
                null, Instant.EPOCH, Instant.EPOCH);
        var accepted = new OrderGateway.Accepted("0000141");
        var completed = new OrderLog(1, 7, "initial", key, "{}", accepted.orderNumber(), Status.ACCEPTED,
                null, Instant.EPOCH, Instant.EPOCH);
        when(logs.acquire(eq(7L), eq(key), anyString(), eq(command))).thenReturn(new OrderLogService.Claim(attempt, true));
        when(gateway.placeOrder(7L, command)).thenReturn(accepted);
        when(logs.complete(attempt, accepted)).thenReturn(completed);
        // when
        var result = mvc.perform(post("/api/me/orders/0000140/" + route).with(authentication(auth)).with(csrf())
                .header("Idempotency-Key", key).contentType("application/json").content(input));
        // then
        result.andExpect(status().isOk()).andExpect(jsonPath("$.data.orderNumber").value("0000141"));
        verify(gateway).placeOrder(7L, command);
    }
}
