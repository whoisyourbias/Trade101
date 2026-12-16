package com.trade101.domain.order.service;

import com.trade101.domain.order.entity.OrderLog;
import com.trade101.domain.order.entity.OrderLog.Status;
import com.trade101.domain.order.gateway.OrderGateway.*;
import com.trade101.domain.order.repository.OrderLogRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class OrderLogService {
    public record Claim(OrderLog log, boolean executable) {}
    private final OrderLogRepository orderLogRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public OrderLogService(OrderLogRepository orderLogRepository, PlatformTransactionManager transactionManager,
            ObjectMapper objectMapper, Clock clock) {
        this.orderLogRepository = orderLogRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public Claim acquire(long memberId, String key, String requestId, Command command) {
        String requestContent = objectMapper.writeValueAsString(command);
        expire();
        Optional<OrderLog> existingOrderLog = transactionTemplate.execute(
                transactionStatus -> orderLogRepository.find(memberId, key));
        if (existingOrderLog.isEmpty()) {
            try {
                return transactionTemplate.execute(transactionStatus -> {
                    orderLogRepository.insert(memberId, key, requestId, requestContent, now());
                    return new Claim(orderLogRepository.find(memberId, key).orElseThrow(), true);
                });
            } catch (DuplicateKeyException conflict) {
                // 중복 INSERT의 트랜잭션을 끝낸 뒤 새 트랜잭션에서 확정된 행을 읽는다.
                existingOrderLog = transactionTemplate.execute(transactionStatus -> orderLogRepository.find(memberId, key));
            }
        }
        OrderLog previousOrderLog = existingOrderLog.orElseThrow();
        if (!objectMapper.readValue(previousOrderLog.requestContent(), Command.class).equals(command)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }
        if (previousOrderLog.status() != Status.NOT_SENT) {
            return new Claim(previousOrderLog, false);
        }
        return transactionTemplate.execute(transactionStatus -> {
            Instant processingStartedAt = now();
            if (!processingStartedAt.isAfter(previousOrderLog.processingStartedAt())) {
                processingStartedAt = previousOrderLog.processingStartedAt().plus(1, ChronoUnit.MICROS);
            }
            boolean executionClaimed = orderLogRepository.claim(
                    previousOrderLog.id(), previousOrderLog.processingStartedAt(), processingStartedAt) == 1;
            return new Claim(orderLogRepository.find(memberId, key).orElseThrow(), executionClaimed);
        });
    }

    public OrderLog complete(OrderLog attempt, Result result) {
        return transactionTemplate.execute(transactionStatus -> {
            if (result instanceof Accepted accepted) {
                orderLogRepository.complete(attempt, Status.ACCEPTED, accepted.orderNumber(), null);
            } else if (result instanceof Rejected rejected) {
                orderLogRepository.complete(attempt, Status.REJECTED, null, rejected.error());
            } else if (result instanceof NotSent notSent) {
                orderLogRepository.complete(attempt, Status.NOT_SENT, null, notSent.error());
            } else {
                orderLogRepository.complete(attempt, Status.UNKNOWN, null, ErrorCode.ORDER_RESULT_UNKNOWN);
            }
            return orderLogRepository.find(attempt.memberId(), attempt.idempotencyKey()).orElseThrow();
        });
    }

    @Scheduled(fixedDelay = 5000)
    public void expire() {
        transactionTemplate.executeWithoutResult(transactionStatus -> orderLogRepository.expire(now().minusSeconds(60)));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
