package com.trade101.domain.order.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.OrderExecutionsResponse;
import com.trade101.domain.order.dto.OrderQueryRequest;
import com.trade101.domain.order.dto.UnfilledOrdersResponse;
import com.trade101.domain.order.service.OrderQueryService;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/orders")
public class OrderQueryController implements OrderQueryApi {
    private final OrderQueryService service;

    public OrderQueryController(OrderQueryService service) {
        this.service = service;
    }

    @Override
    @GetMapping("/unfilled")
    public ApiResponse<UnfilledOrdersResponse> unfilled(@AuthenticationPrincipal Identity identity,
            @RequestParam(required = false) String stockCode,
            @RequestParam(required = false) String side,
            @RequestParam(required = false) String cursor,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getUnfilled(identity, new OrderQueryRequest(stockCode, side, cursor)));
    }

    @Override
    @GetMapping("/executions")
    public ApiResponse<OrderExecutionsResponse> executions(@AuthenticationPrincipal Identity identity,
            @RequestParam(required = false) String stockCode,
            @RequestParam(required = false) String side,
            @RequestParam(required = false) String cursor,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getExecutions(identity, new OrderQueryRequest(stockCode, side, cursor)));
    }
}
