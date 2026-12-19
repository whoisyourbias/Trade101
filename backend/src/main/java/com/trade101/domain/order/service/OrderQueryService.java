package com.trade101.domain.order.service;

import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.OrderQueryRequest;
import com.trade101.domain.order.dto.UnfilledOrdersResponse;
import com.trade101.domain.order.dto.OrderExecutionsResponse;
import com.trade101.domain.order.gateway.OrderQueryGateway;
import com.trade101.domain.order.gateway.OrderQueryCondition;
import com.trade101.domain.order.gateway.OrderSideFilter;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class OrderQueryService {
    private final OrderQueryGateway gateway;
    private final MemberSessionService sessions;

    public OrderQueryService(OrderQueryGateway gateway, MemberSessionService sessions) {
        this.gateway = gateway;
        this.sessions = sessions;
    }

    public UnfilledOrdersResponse getUnfilled(Identity identity, OrderQueryRequest request) {
        sessions.requireCurrent(identity);
        var page = gateway.getUnfilled(identity.memberId(), condition(request));
        sessions.requireCurrent(identity);
        return new UnfilledOrdersResponse(page.items().stream().map(UnfilledOrdersResponse.Item::from).toList(),
                page.nextCursor() != null, page.nextCursor());
    }

    public OrderExecutionsResponse getExecutions(Identity identity, OrderQueryRequest request) {
        sessions.requireCurrent(identity);
        var page = gateway.getExecutions(identity.memberId(), condition(request));
        sessions.requireCurrent(identity);
        return new OrderExecutionsResponse(page.items().stream().map(OrderExecutionsResponse.Item::from).toList(),
                page.nextCursor() != null, page.nextCursor());
    }

    private OrderQueryCondition condition(OrderQueryRequest request) {
        if (request.stockCode() != null && !request.stockCode().matches("[0-9A-Z]{6}")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (invalidCursor(request.cursor())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        OrderSideFilter side;
        try {
            side = request.side() == null ? OrderSideFilter.ALL : OrderSideFilter.valueOf(request.side());
        } catch (IllegalArgumentException failure) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return new OrderQueryCondition(request.stockCode(), side, Optional.ofNullable(request.cursor()));
    }

    private boolean invalidCursor(String cursor) {
        return cursor != null && (cursor.isBlank() || cursor.length() > 50
                || cursor.chars().anyMatch(c -> c < 32 || c == 127));
    }
}
