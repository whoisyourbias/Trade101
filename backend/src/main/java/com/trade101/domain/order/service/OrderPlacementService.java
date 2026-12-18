package com.trade101.domain.order.service;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.AmendOrderRequest;
import com.trade101.domain.order.dto.CancelOrderRequest;
import com.trade101.domain.order.dto.OrderAcceptedResponse;
import com.trade101.domain.order.dto.PlaceOrderRequest;
import com.trade101.domain.order.entity.OrderLog;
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

@Service
public class OrderPlacementService {
    private static final long MAX_ORDER_VALUE = 999999999999L;
    private static final Logger LOG = LoggerFactory.getLogger(OrderPlacementService.class);
    private final OrderGateway orderGateway;
    private final OrderLogService orderLogService;

    public OrderPlacementService(OrderGateway orderGateway, OrderLogService orderLogService) {
        this.orderGateway = orderGateway;
        this.orderLogService = orderLogService;
    }

    public OrderAcceptedResponse buy(Identity identity, String key, String requestId, PlaceOrderRequest body) {
        return execute(identity, key(key), requestId, placementCommand("BUY", body));
    }

    public OrderAcceptedResponse sell(Identity identity, String key, String requestId, PlaceOrderRequest body) {
        return execute(identity, key(key), requestId, placementCommand("SELL", body));
    }

    public OrderAcceptedResponse amend(Identity identity, String key, String requestId, String targetOrderNumber,
            AmendOrderRequest body) {
        if (body == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Command command = changeCommand("AMEND", targetOrderNumber, body.stockCode(), body.quantity(), positive(body.price()));
        return execute(identity, key(key), requestId, command);
    }

    public OrderAcceptedResponse cancel(Identity identity, String key, String requestId, String targetOrderNumber,
            CancelOrderRequest body) {
        if (body == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Command command = changeCommand("CANCEL", targetOrderNumber, body.stockCode(), body.quantity(), null);
        return execute(identity, key(key), requestId, command);
    }

    private OrderAcceptedResponse execute(Identity identity, String normalizedKey, String requestId, Command command) {
        OrderLogService.Claim orderClaim = orderLogService.acquire(identity.memberId(), normalizedKey, requestId, command);
        OrderLog orderLog = orderClaim.log();
        if (orderClaim.executable()) {
            Result result;
            try {
                result = orderGateway.placeOrder(identity.memberId(), command);
            } catch (RuntimeException unexpected) {
                // 미전송을 보장하는 게이트웨이 결과가 없는 예외는 재전송을 허용하지 않는다.
                result = new Unknown();
            }
            orderLog = saveResult(orderLog, result);
        }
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

    private Command placementCommand(String action, PlaceOrderRequest body) {
        if (body == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String stockCode = body.stockCode();
        String orderType = body.orderType();
        if (stockCode == null || !stockCode.matches("^[0-9A-Z]{6}$")
                || !("LIMIT".equals(orderType) || "MARKET".equals(orderType))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        long quantity = positive(body.quantity());
        Long price = null;
        if ("LIMIT".equals(orderType)) {
            price = positive(body.price());
        } else if (body.price() != null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return new Command(action, stockCode, orderType, quantity, price);
    }

    private Command changeCommand(String action, String targetOrderNumber, String stockCode, Long quantity, Long price) {
        if (!validStockCode(stockCode) || targetOrderNumber == null || !targetOrderNumber.matches("[0-9]{1,7}")
                || quantity == null || quantity < 0 || quantity > MAX_ORDER_VALUE) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return new Command(action, stockCode, null, quantity, price, targetOrderNumber);
    }

    private boolean validStockCode(String stockCode) {
        return stockCode != null && stockCode.matches("[0-9]{6}");
    }

    private long positive(Long value) {
        if (value == null || value < 1 || value > MAX_ORDER_VALUE) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return value;
    }
}
