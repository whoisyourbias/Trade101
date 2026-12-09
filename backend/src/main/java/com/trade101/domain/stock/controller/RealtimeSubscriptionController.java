package com.trade101.domain.stock.controller;

import com.trade101.domain.stock.dto.StockSubscriptionResponse;
import com.trade101.domain.stock.gateway.RealtimeStockCode;
import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway.RequestLifetime;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.response.ApiResponse;
import com.trade101.global.sse.SseMemberIdentity;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.OptionalLong;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.context.request.async.DeferredResult;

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
    DeferredResult<ApiResponse<StockSubscriptionResponse>> subscribe(@PathVariable String stockCode,
            HttpServletRequest request) {
        return change(request, stockCode, true);
    }

    @DeleteMapping
    @Operation(summary = "본인 실시간 종목 시세 구독 해제")
    DeferredResult<ApiResponse<StockSubscriptionResponse>> unsubscribe(@PathVariable String stockCode,
            HttpServletRequest request) {
        return change(request, stockCode, false);
    }

    private DeferredResult<ApiResponse<StockSubscriptionResponse>> change(HttpServletRequest request,
            String stockCode, boolean subscribed) {
        var owner = identity.authenticatedOwner(request)
                .orElseThrow(() -> new BusinessException(ErrorCode.SSE_AUTHENTICATION_REQUIRED));
        if (!RealtimeStockCode.valid(stockCode)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }

        var lifetime = new RequestLifetime();
        var response = new DeferredResult<ApiResponse<StockSubscriptionResponse>>();
        response.onTimeout(() -> {
            lifetime.expire();
            response.setErrorResult(new AsyncRequestTimeoutException());
        });
        response.onError(error -> lifetime.expire());
        response.onCompletion(lifetime::expire);
        subscriptions.change(owner, stockCode, subscribed, lifetime).whenComplete((ignored, error) -> {
            if (lifetime.isExpired()) {
                return;
            }
            if (error == null) {
                response.setResult(ApiResponse.ok(new StockSubscriptionResponse(stockCode, subscribed)));
            } else {
                response.setErrorResult(error);
            }
        });
        return response;
    }
}
