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
    private final OrderLogRepository logs;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final Clock clock;

    public OrderLogService(OrderLogRepository logs, PlatformTransactionManager manager, ObjectMapper json, Clock clock) {
        this.logs = logs;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.json = json;
        this.clock = clock;
    }

    public Claim acquire(long memberId, String key, String requestId, Command command) {
        String content = json.writeValueAsString(command);
        expire();
        var existing = transactions.execute(tx -> logs.find(memberId, key));
        if (existing.isEmpty()) {
            try {
                return transactions.execute(tx -> {
                    logs.insert(memberId, key, requestId, content, now());
                    return new Claim(logs.find(memberId, key).orElseThrow(), true);
                });
            } catch (DuplicateKeyException conflict) {
                // 중복 INSERT의 트랜잭션을 끝낸 뒤 새 트랜잭션에서 확정된 행을 읽는다.
                existing = transactions.execute(tx -> logs.find(memberId, key));
            }
        }
        var previous = existing.orElseThrow();
        if (!json.readValue(previous.requestContent(), Command.class).equals(command)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }
        if (previous.status() != Status.NOT_SENT) {
            return new Claim(previous, false);
        }
        Instant started = now();
        if (!started.isAfter(previous.processingStartedAt())) {
            started = previous.processingStartedAt().plus(1, ChronoUnit.MICROS);
        }
        Instant attemptStarted = started;
        return transactions.execute(tx -> {
            boolean claimed = logs.claim(previous.id(), attemptStarted) == 1;
            return new Claim(logs.find(memberId, key).orElseThrow(), claimed);
        });
    }

    public OrderLog complete(OrderLog attempt, Result result) {
        return transactions.execute(tx -> {
            if (result instanceof Accepted accepted) {
                logs.complete(attempt, Status.ACCEPTED, accepted.orderNumber(), null);
            } else if (result instanceof Rejected rejected) {
                logs.complete(attempt, Status.REJECTED, null, rejected.error());
            } else if (result instanceof NotSent notSent) {
                logs.complete(attempt, Status.NOT_SENT, null, notSent.error());
            } else {
                logs.complete(attempt, Status.UNKNOWN, null, ErrorCode.ORDER_RESULT_UNKNOWN);
            }
            return logs.find(attempt.memberId(), attempt.idempotencyKey()).orElseThrow();
        });
    }

    @Scheduled(fixedDelay = 5000)
    public void expire() {
        transactions.executeWithoutResult(tx -> logs.expire(now().minusSeconds(60)));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
