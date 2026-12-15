package com.trade101.domain.order.service;

import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.entity.OrderLog;
import com.trade101.domain.order.dto.OrderAcceptedResponse;
import com.trade101.domain.order.gateway.OrderGateway;
import com.trade101.domain.order.gateway.OrderGateway.Command;
import com.trade101.domain.order.gateway.OrderGateway.Result;
import com.trade101.domain.order.gateway.OrderGateway.Unknown;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
public class OrderPlacementService {
    private static final Logger LOG = LoggerFactory.getLogger(OrderPlacementService.class);
    private final OrderGateway orderGateway;
    private final OrderLogService orderLogService;
    private final MemberSessionService memberSessionService;

    public OrderPlacementService(OrderGateway orderGateway, OrderLogService orderLogService,
            MemberSessionService memberSessionService) {
        this.orderGateway = orderGateway;
        this.orderLogService = orderLogService;
        this.memberSessionService = memberSessionService;
    }

    public OrderAcceptedResponse buy(Identity identity, String key, String requestId, JsonNode body) {
        return place(identity, key, requestId, "BUY", body);
    }

    public OrderAcceptedResponse sell(Identity identity, String key, String requestId, JsonNode body) {
        return place(identity, key, requestId, "SELL", body);
    }

    private OrderAcceptedResponse place(Identity identity, String key, String requestId, String action, JsonNode body) {
        memberSessionService.requireCurrent(identity);
        String normalizedKey = key(key);
        Command command = command(action, body);
        OrderLogService.Claim orderClaim = orderLogService.acquire(identity.memberId(), normalizedKey, requestId, command);
        OrderLog orderLog = orderClaim.log();
        if (orderClaim.executable()) {
            Result result;
            try {
                memberSessionService.requireCurrent(identity);
            } catch (BusinessException failure) {
                orderLogService.complete(orderLog, new OrderGateway.NotSent(failure.getErrorCode()));
                throw failure;
            }
            try {
                result = orderGateway.placeOrder(identity.memberId(), command);
            } catch (RuntimeException unexpected) {
                // 미전송을 보장하는 게이트웨이 결과가 없는 예외는 재전송을 허용하지 않는다.
                result = new Unknown();
            }
            orderLog = saveResult(orderLog, result);
        }
        memberSessionService.requireCurrent(identity);
        return response(orderLog);
    }

    private OrderLog saveResult(OrderLog attempt, Result result) {
        if (result instanceof OrderGateway.NotSent) {
            return orderLogService.complete(attempt, result);
        }
        try {
            return orderLogService.complete(attempt, result);
        } catch (DataAccessException | TransactionException failure) {
            LOG.warn("Order result persistence failed orderLogId={} exceptionType={}",
                    attempt.id(), failure.getClass().getSimpleName());
            // 실패한 저장 트랜잭션이 끝난 뒤 새 트랜잭션으로 한 번만 기록한다.
            try {
                orderLogService.complete(attempt, new Unknown());
            } catch (DataAccessException | TransactionException fallbackFailure) {
                LOG.warn("Order unknown persistence failed orderLogId={} exceptionType={}",
                        attempt.id(), fallbackFailure.getClass().getSimpleName());
            }
            throw new BusinessException(ErrorCode.ORDER_RESULT_UNKNOWN);
        }
    }

    private OrderAcceptedResponse response(OrderLog orderLog) {
        return switch (orderLog.status()) {
            case ACCEPTED -> new OrderAcceptedResponse(orderLog.orderNumber(), "ACCEPTED");
            case PROCESSING -> throw new BusinessException(ErrorCode.ORDER_PROCESSING);
            case UNKNOWN -> throw new BusinessException(ErrorCode.ORDER_RESULT_UNKNOWN);
            case REJECTED, NOT_SENT -> throw new BusinessException(orderLog.error());
        };
    }

    private String key(String key) {
        if (key == null || !key.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return UUID.fromString(key).toString();
    }

    private Command command(String action, JsonNode body) {
        if (body == null || !body.isObject() || !("BUY".equals(action) || "SELL".equals(action))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        JsonNode stockCodeNode = body.get("stockCode");
        JsonNode orderTypeNode = body.get("orderType");
        if (stockCodeNode == null || !stockCodeNode.isString() || !stockCodeNode.stringValue().matches("[0-9]{6}")
                || orderTypeNode == null || !orderTypeNode.isString()
                || !("LIMIT".equals(orderTypeNode.stringValue()) || "MARKET".equals(orderTypeNode.stringValue()))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        long quantity = positive(body.get("quantity"));
        Long price = null;
        if ("LIMIT".equals(orderTypeNode.stringValue())) {
            price = positive(body.get("price"));
        } else if (body.has("price")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return new Command(action, stockCodeNode.stringValue(), orderTypeNode.stringValue(), quantity, price);
    }

    private long positive(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < 1 || value.longValue() > 999999999999L) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return value.longValue();
    }
}
