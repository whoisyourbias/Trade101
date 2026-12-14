package com.trade101.domain.account.controller;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.trade101.domain.account.dto.AccountBalanceResponse;
import com.trade101.domain.account.dto.AccountDepositResponse;
import com.trade101.domain.account.gateway.AccountQueryGateway.BalanceSummary;
import com.trade101.domain.account.service.AccountQueryService;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.config.SecurityConfig;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AccountQueryController.class)
@Import({SecurityConfig.class, AccountQueryControllerTest.SecurityTestConfig.class})
class AccountQueryControllerTest {
    @org.springframework.boot.test.context.TestConfiguration
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class SecurityTestConfig {}

    @Autowired MockMvc mvc;
    @MockitoBean AccountQueryService service;
    @MockitoBean MemberSessionService sessions;
    final Identity identity = new Identity(1, 1, "session");

    @Test
    @DisplayName("비로그인 계좌 조회는 인증 오류로 거절한다")
    void deposit_rejectsRequest_anonymous() throws Exception {
        // given
        String path = "/api/me/account/deposit";
        // when
        var result = mvc.perform(get(path));
        // then
        result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("CSRF 없이 예수금을 조회하고 누락 필드와 조회 시각을 반환한다")
    void deposit_returnsNullableFields_authenticated() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        when(service.getDeposit(identity)).thenReturn(new AccountDepositResponse(null, null, null, null, Instant.EPOCH));
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        // when
        var result = mvc.perform(get("/api/me/account/deposit").with(authentication(auth)));
        // then
        result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.hasKey("depositAmount")))
                .andExpect(jsonPath("$.data.queriedAt").value("1970-01-01T00:00:00Z"));
    }

    @Test
    @DisplayName("URL로 전달된 커서를 그대로 서비스에 전달하고 마지막 페이지를 반환한다")
    void balance_passesCursor_authenticated() throws Exception {
        // given
        when(sessions.touch(identity)).thenReturn(true);
        when(service.getBalance(identity, "a+b/==")).thenReturn(new AccountBalanceResponse(
                new BalanceSummary(null, null, null, null), List.of(), false, null, Instant.EPOCH));
        var auth = new UsernamePasswordAuthenticationToken(identity, null, List.of());
        // when
        var result = mvc.perform(get(java.net.URI.create("/api/me/account/balance?cursor=a%2Bb%2F%3D%3D")).with(authentication(auth)));
        // then
        result.andExpect(status().isOk()).andExpect(jsonPath("$.data.hasMore").value(false))
                .andExpect(jsonPath("$.data.holdings").isEmpty())
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.hasKey("nextCursor")));
        verify(service).getBalance(identity, "a+b/==");
    }
}
