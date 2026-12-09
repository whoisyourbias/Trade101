package com.trade101.domain.stock.controller;

import com.trade101.domain.stock.dto.StockSubscriptionResponse;
import com.trade101.domain.stock.gateway.RealtimeStockCode;
import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.response.ApiResponse;
import com.trade101.global.sse.SseMemberIdentity;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.OptionalLong;
import java.util.concurrent.CompletionStage;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stocks/{stockCode}/subscription")
class RealtimeSubscriptionController {
    private final RealtimeSubscriptionGateway subscriptions;
    private final SseMemberIdentity identity;

    RealtimeSubscriptionController(RealtimeSubscriptionGateway subscriptions, ObjectProvider<SseMemberIdentity> identity) {
        this.subscriptions = subscriptions;
        this.identity = identity.getIfAvailable(() -> request -> OptionalLong.empty());
    }

    @PutMapping
    @Operation(summary = "본인 실시간 종목 시세 구독")
    CompletionStage<ApiResponse<StockSubscriptionResponse>> subscribe(@PathVariable String stockCode,
            HttpServletRequest request) {
        return change(request, stockCode, true);
    }

    @DeleteMapping
    @Operation(summary = "본인 실시간 종목 시세 구독 해제")
    CompletionStage<ApiResponse<StockSubscriptionResponse>> unsubscribe(@PathVariable String stockCode,
            HttpServletRequest request) {
        return change(request, stockCode, false);
    }

    private CompletionStage<ApiResponse<StockSubscriptionResponse>> change(HttpServletRequest request,
            String stockCode, boolean subscribed) {
        var owner = identity.authenticatedOwner(request)
                .orElseThrow(() -> new BusinessException(ErrorCode.SSE_AUTHENTICATION_REQUIRED));
        if (!RealtimeStockCode.valid(stockCode)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }

        return subscriptions.change(owner, stockCode, subscribed)
                .thenApply(ignored -> ApiResponse.ok(new StockSubscriptionResponse(stockCode, subscribed)));
    }
}
