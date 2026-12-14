package com.trade101.domain.order.controller;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.*;
import com.trade101.domain.order.service.OrderQueryService;
import com.trade101.global.config.SecurityConfig;
import java.util.List;
import java.net.URI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderQueryController.class)
@Import({SecurityConfig.class, OrderQueryControllerTest.SecurityTestConfig.class})
class OrderQueryControllerTest {
    @org.springframework.boot.test.context.TestConfiguration
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class SecurityTestConfig {}

    @Autowired MockMvc mvc;
    @MockitoBean OrderQueryService service;
    @MockitoBean MemberSessionService sessions;
    final Identity identity = new Identity(1, 1, "session");

    @ParameterizedTest
    @ValueSource(strings = {"unfilled", "executions"})
    @DisplayName("비로그인 주문 조회는 인증 오류로 거절한다")
    void getOrders_rejectsRequest_anonymous(String kind) throws Exception {
        // given
        String path = "/api/me/orders/" + kind;
        // when
        var result = mvc.perform(get(path));
        // then
        result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unfilled", "executions"})
    @DisplayName("CSRF와 멱등성 키 없이 조회하고 URL 커서를 원문으로 전달한다")
    void getOrders_returnsPage_authenticated(String kind) throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        var request = new OrderQueryRequest("005930", "BUY", "a+b/==");
        when(service.getUnfilled(identity, request)).thenReturn(new UnfilledOrdersResponse(List.of(), false, null));
        when(service.getExecutions(identity, request)).thenReturn(new OrderExecutionsResponse(List.of(), false, null));
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        // when
        var result = mvc.perform(get(URI.create("/api/me/orders/" + kind
                + "?stockCode=005930&side=BUY&cursor=a%2Bb%2F%3D%3D")).with(authentication(auth)));
        // then
        result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(true)).andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.hasMore").value(false))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.hasKey("nextCursor")));
        if (kind.equals("unfilled")) {
            verify(service).getUnfilled(identity, request);
        } else {
            verify(service).getExecutions(identity, request);
        }
    }
}
