package com.trade101.domain.order.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.OrderQueryRequest;
import com.trade101.domain.order.dto.UnfilledOrdersResponse;
import com.trade101.domain.order.dto.OrderExecutionsResponse;
import com.trade101.domain.order.service.OrderQueryService;
import com.trade101.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/orders")
public class OrderQueryController {
    private final OrderQueryService service;

    public OrderQueryController(OrderQueryService service) {
        this.service = service;
    }

    @GetMapping("/unfilled")
    @Operation(summary = "모의투자 미체결 페이지 조회")
    public ApiResponse<UnfilledOrdersResponse> unfilled(@AuthenticationPrincipal Identity identity,
            @Parameter(description = "6자리 종목코드. 생략 시 전체 종목") @RequestParam(required = false) String stockCode,
            @Parameter(description = "ALL, BUY, SELL. 생략 시 ALL") @RequestParam(required = false) String side,
            @Parameter(description = "직전 응답의 nextCursor 원문") @RequestParam(required = false) String cursor,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getUnfilled(identity, new OrderQueryRequest(stockCode, side, cursor)));
    }

    @GetMapping("/executions")
    @Operation(summary = "모의투자 체결 페이지 조회")
    public ApiResponse<OrderExecutionsResponse> executions(@AuthenticationPrincipal Identity identity,
            @Parameter(description = "6자리 종목코드. 생략 시 전체 종목") @RequestParam(required = false) String stockCode,
            @Parameter(description = "ALL, BUY, SELL. 생략 시 ALL") @RequestParam(required = false) String side,
            @Parameter(description = "직전 응답의 nextCursor 원문") @RequestParam(required = false) String cursor,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getExecutions(identity, new OrderQueryRequest(stockCode, side, cursor)));
    }
}
