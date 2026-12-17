package com.trade101.domain.order.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.AmendOrderRequest;
import com.trade101.domain.order.dto.CancelOrderRequest;
import com.trade101.domain.order.dto.OrderAcceptedResponse;
import com.trade101.domain.order.dto.PlaceOrderRequest;
import com.trade101.domain.order.filter.OrderRequestIdFilter;
import com.trade101.domain.order.service.OrderPlacementService;
import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/orders")
public class OrderPlacementController implements OrderPlacementApi {
    private final OrderPlacementService orderPlacementService;

    public OrderPlacementController(OrderPlacementService orderPlacementService) {
        this.orderPlacementService = orderPlacementService;
    }

    @Override
    @PostMapping("/buy")
    public ApiResponse<OrderAcceptedResponse> buy(@AuthenticationPrincipal Identity identity,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody PlaceOrderRequest body, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(orderPlacementService.buy(identity, key,
                (String) request.getAttribute(OrderRequestIdFilter.ATTRIBUTE), body));
    }

    @Override
    @PostMapping("/sell")
    public ApiResponse<OrderAcceptedResponse> sell(@AuthenticationPrincipal Identity identity,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody PlaceOrderRequest body, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(orderPlacementService.sell(identity, key,
                (String) request.getAttribute(OrderRequestIdFilter.ATTRIBUTE), body));
    }

    @Override
    @PostMapping("/{targetOrderNumber}/corrections")
    public ApiResponse<OrderAcceptedResponse> amend(@AuthenticationPrincipal Identity identity,
            @PathVariable("targetOrderNumber") String targetOrderNumber,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody AmendOrderRequest body, HttpServletRequest request) {
        return ApiResponse.ok(orderPlacementService.amend(identity, key,
                (String) request.getAttribute(OrderRequestIdFilter.ATTRIBUTE), targetOrderNumber, body));
    }

    @Override
    @PostMapping("/{targetOrderNumber}/cancellations")
    public ApiResponse<OrderAcceptedResponse> cancel(@AuthenticationPrincipal Identity identity,
            @PathVariable("targetOrderNumber") String targetOrderNumber,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody CancelOrderRequest body, HttpServletRequest request) {
        return ApiResponse.ok(orderPlacementService.cancel(identity, key,
                (String) request.getAttribute(OrderRequestIdFilter.ATTRIBUTE), targetOrderNumber, body));
    }
}
