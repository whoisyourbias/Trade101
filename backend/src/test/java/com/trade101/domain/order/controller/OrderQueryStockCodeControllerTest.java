package com.trade101.domain.order.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.gateway.OrderQueryCondition;
import com.trade101.domain.order.gateway.OrderQueryGateway;
import com.trade101.domain.order.gateway.OrderSideFilter;
import com.trade101.domain.order.service.OrderQueryService;
import com.trade101.global.config.SecurityConfig;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderQueryController.class)
@Import({SecurityConfig.class, OrderQueryService.class, OrderQueryStockCodeControllerTest.SecurityTestConfig.class})
class OrderQueryStockCodeControllerTest {
    @org.springframework.boot.test.context.TestConfiguration
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class SecurityTestConfig {}

    @Autowired MockMvc mvc;
    @MockitoBean OrderQueryGateway gateway;
    @MockitoBean MemberSessionService sessions;
    final Identity identity = new Identity(1, 1, "session");
    final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());

    @ParameterizedTest
    @ValueSource(strings = {"unfilled", "executions"})
    @DisplayName("영문 대문자가 포함된 6자리 종목코드 필터는 외부 조회 조건으로 전달되고 200을 반환한다")
    void getOrders_returnsPage_alphanumericStockCode(String kind) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var condition = new OrderQueryCondition("0001A0", OrderSideFilter.ALL, Optional.empty());
        when(gateway.getUnfilled(1L, condition)).thenReturn(new OrderQueryGateway.UnfilledPage(List.of(), null));
        when(gateway.getExecutions(1L, condition)).thenReturn(new OrderQueryGateway.ExecutionPage(List.of(), null));
        // when
        var result = mvc.perform(get("/api/me/orders/" + kind).param("stockCode", "0001A0").with(authentication(auth)));
        // then
        result.andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        if (kind.equals("unfilled")) {
            verify(gateway).getUnfilled(1L, condition);
        } else {
            verify(gateway).getExecutions(1L, condition);
        }
    }

    @ParameterizedTest
    @CsvSource({"unfilled,0001a0", "executions,0001a0", "unfilled,00010", "executions,00010",
            "unfilled,0001-0", "executions,0001-0"})
    @DisplayName("소문자·길이 오류·특수문자 종목코드 필터는 외부 조회 없이 400으로 거절한다")
    void getOrders_rejectsInput_invalidStockCode(String kind, String stockCode) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        // when
        var result = mvc.perform(get("/api/me/orders/" + kind).param("stockCode", stockCode).with(authentication(auth)));
        // then
        result.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        verify(gateway, never()).getUnfilled(eq(1L), any());
        verify(gateway, never()).getExecutions(eq(1L), any());
    }
}
