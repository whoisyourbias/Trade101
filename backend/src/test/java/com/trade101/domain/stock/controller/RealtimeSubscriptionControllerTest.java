package com.trade101.domain.stock.controller;

import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.sse.SseMemberIdentity;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(RealtimeSubscriptionController.class)
class RealtimeSubscriptionControllerTest {
    private static final SseMemberIdentity.Owner OWNER = new SseMemberIdentity.Owner(1, "login");

    @Autowired MockMvc mvc;
    @MockitoBean SseMemberIdentity identity;
    @MockitoBean RealtimeSubscriptionGateway gateway;

    @Test
    @DisplayName("키움 승인이 끝난 후 서버 인증 회원의 종목 구독 결과를 반환한다")
    void subscribe_returnsConfirmedStock_authenticatedOwner() throws Exception {
        // given
        when(identity.authenticatedOwner(any())).thenReturn(Optional.of(OWNER));
        when(gateway.change(eq(OWNER), eq("005930"), eq(true), any())).thenReturn(CompletableFuture.completedFuture(null));

        // when
        var request = mvc.perform(put("/api/stocks/005930/subscription?memberId=99")).andReturn();

        // then
        mvc.perform(asyncDispatch(request)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stockCode").value("005930"))
                .andExpect(jsonPath("$.data.subscribed").value(true));
    }

    @Test
    @DisplayName("인증되지 않거나 잘못된 종목이면 키움 연결에 접근하지 않는다")
    void change_rejectsInvalidRequest_unauthenticatedOrInvalidCode() throws Exception {
        // given
        when(identity.authenticatedOwner(any())).thenReturn(Optional.empty(), Optional.of(OWNER));

        // when
        var unauthorized = mvc.perform(put("/api/stocks/005930/subscription"));
        var invalid = mvc.perform(delete("/api/stocks/00593/subscription"));

        // then
        unauthorized.andExpect(status().isUnauthorized());
        invalid.andExpect(status().isBadRequest());
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("등록 준비가 끝나지 않거나 키움이 해제를 거절하면 공통 오류를 반환한다")
    void unsubscribe_returnsContractErrors_gatewayFails() throws Exception {
        // given
        when(identity.authenticatedOwner(any())).thenReturn(Optional.of(OWNER));
        when(gateway.change(eq(OWNER), eq("005930_NX"), eq(false), any()))
                .thenReturn(CompletableFuture.failedFuture(new BusinessException(ErrorCode.REALTIME_SUBSCRIPTION_NOT_READY)))
                .thenReturn(CompletableFuture.failedFuture(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR)));

        // when
        var pending = mvc.perform(delete("/api/stocks/005930_NX/subscription")).andReturn();
        var rejected = mvc.perform(delete("/api/stocks/005930_NX/subscription")).andReturn();

        // then
        mvc.perform(asyncDispatch(pending)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REALTIME_SUBSCRIPTION_NOT_READY"));
        mvc.perform(asyncDispatch(rejected)).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("KIWOOM_UPSTREAM_ERROR"));
    }
    @Test
    @DisplayName("종목 해제 성공 응답에는 확정된 종목 식별자와 해제 상태가 포함된다")
    void unsubscribe_returnsConfirmedStock_gatewaySucceeds() throws Exception {
        // given
        when(identity.authenticatedOwner(any())).thenReturn(Optional.of(OWNER));
        when(gateway.change(eq(OWNER), eq("005930"), eq(false), any())).thenReturn(CompletableFuture.completedFuture(null));

        // when
        var request = mvc.perform(delete("/api/stocks/005930/subscription")).andReturn();

        // then
        mvc.perform(asyncDispatch(request)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stockCode").value("005930"))
                .andExpect(jsonPath("$.data.subscribed").value(false));
    }
}
