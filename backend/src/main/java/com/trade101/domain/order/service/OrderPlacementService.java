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
    private final OrderGateway gateway;
    private final OrderLogService logs;
    private final MemberSessionService sessions;

    public OrderPlacementService(OrderGateway gateway, OrderLogService logs, MemberSessionService sessions) {
        this.gateway = gateway;
        this.logs = logs;
        this.sessions = sessions;
    }

    public OrderAcceptedResponse buy(Identity identity, String key, String requestId, JsonNode body) {
        return place(identity, key, requestId, "BUY", body);
    }

    public OrderAcceptedResponse sell(Identity identity, String key, String requestId, JsonNode body) {
        return place(identity, key, requestId, "SELL", body);
    }

    private OrderAcceptedResponse place(Identity identity, String key, String requestId, String action, JsonNode body) {
        sessions.requireCurrent(identity);
        String normalizedKey = key(key);
        Command command = command(action, body);
        var claim = logs.acquire(identity.memberId(), normalizedKey, requestId, command);
        var log = claim.log();
        if (claim.executable()) {
            Result result;
            try {
                sessions.requireCurrent(identity);
            } catch (BusinessException failure) {
                logs.complete(log, new OrderGateway.NotSent(failure.getErrorCode()));
                throw failure;
            }
            try {
                result = gateway.placeOrder(identity.memberId(), command);
            } catch (RuntimeException unexpected) {
                // 미전송을 보장하는 게이트웨이 결과가 없는 예외는 재전송을 허용하지 않는다.
                result = new Unknown();
            }
            log = saveResult(log, result);
        }
        sessions.requireCurrent(identity);
        return response(log);
    }

    private OrderLog saveResult(OrderLog attempt, Result result) {
        if (result instanceof OrderGateway.NotSent) {
            return logs.complete(attempt, result);
        }
        try {
            return logs.complete(attempt, result);
        } catch (DataAccessException | TransactionException failure) {
            LOG.warn("Order result persistence failed orderLogId={} exceptionType={}",
                    attempt.id(), failure.getClass().getSimpleName());
            // 실패한 저장 트랜잭션이 끝난 뒤 새 트랜잭션으로 한 번만 기록한다.
            try {
                logs.complete(attempt, new Unknown());
            } catch (DataAccessException | TransactionException fallbackFailure) {
                LOG.warn("Order unknown persistence failed orderLogId={} exceptionType={}",
                        attempt.id(), fallbackFailure.getClass().getSimpleName());
            }
            throw new BusinessException(ErrorCode.ORDER_RESULT_UNKNOWN);
        }
    }

    private OrderAcceptedResponse response(OrderLog log) {
        return switch (log.status()) {
            case ACCEPTED -> new OrderAcceptedResponse(log.orderNumber(), "ACCEPTED");
            case PROCESSING -> throw new BusinessException(ErrorCode.ORDER_PROCESSING);
            case UNKNOWN -> throw new BusinessException(ErrorCode.ORDER_RESULT_UNKNOWN);
            case REJECTED, NOT_SENT -> throw new BusinessException(log.error());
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
        var stock = body.get("stockCode");
        var type = body.get("orderType");
        if (stock == null || !stock.isString() || !stock.stringValue().matches("[0-9]{6}")
                || type == null || !type.isString()
                || !("LIMIT".equals(type.stringValue()) || "MARKET".equals(type.stringValue()))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        long quantity = positive(body.get("quantity"));
        Long price = null;
        if ("LIMIT".equals(type.stringValue())) {
            price = positive(body.get("price"));
        } else if (body.has("price")) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return new Command(action, stock.stringValue(), type.stringValue(), quantity, price);
    }

    private long positive(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < 1 || value.longValue() > 999999999999L) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return value.longValue();
    }
}
