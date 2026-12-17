package com.trade101.domain.order.repository;

import com.trade101.domain.order.entity.OrderLog;
import com.trade101.domain.order.entity.OrderLog.Status;
import com.trade101.global.error.ErrorCode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class OrderLogRepository {
    private static final RowMapper<OrderLog> ORDER_LOG_ROW_MAPPER = (resultSet, rowNumber) -> new OrderLog(resultSet.getLong("id"),
            resultSet.getLong("member_id"), resultSet.getString("request_id"), resultSet.getString("idempotency_key"),
            resultSet.getString("request_content"), resultSet.getString("kiwoom_order_no"), Status.valueOf(resultSet.getString("status")),
            resultSet.getString("error_code") == null ? null : ErrorCode.valueOf(resultSet.getString("error_code")),
            resultSet.getTimestamp("created_at").toInstant(), resultSet.getTimestamp("processing_started_at").toInstant());
    private final JdbcTemplate jdbcTemplate;

    public OrderLogRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(long memberId, String key, String requestId, String requestContent, Instant now) {
        jdbcTemplate.update("""
                INSERT INTO order_logs(member_id, idempotency_key, request_id, request_content, status,
                    created_at, processing_started_at) VALUES (?, ?, ?, ?, 'PROCESSING', ?, ?)
                """, memberId, key, requestId, requestContent, Timestamp.from(now), Timestamp.from(now));
    }

    public Optional<OrderLog> find(long memberId, String key) {
        return jdbcTemplate.query("SELECT * FROM order_logs WHERE member_id=? AND idempotency_key=?", ORDER_LOG_ROW_MAPPER, memberId, key)
                .stream().findFirst();
    }

    public int claim(long id, Instant expectedStartedAt, Instant newStartedAt) {
        return jdbcTemplate.update("""
                UPDATE order_logs SET status='PROCESSING', processing_started_at=?, error_code=NULL
                WHERE id=? AND status='NOT_SENT' AND processing_started_at=?
                """, Timestamp.from(newStartedAt), id, Timestamp.from(expectedStartedAt));
    }

    public int complete(OrderLog orderAttempt, Status status, String orderNumber, ErrorCode errorCode) {
        String updatableStatuses = status == Status.ACCEPTED || status == Status.REJECTED
                ? "('PROCESSING','UNKNOWN')" : "('PROCESSING')";
        return jdbcTemplate.update("""
                UPDATE order_logs SET status=?, kiwoom_order_no=?, error_code=?
                WHERE id=? AND processing_started_at=? AND status IN
                """ + updatableStatuses, status.name(), orderNumber, errorCode == null ? null : errorCode.name(),
                orderAttempt.id(), Timestamp.from(orderAttempt.processingStartedAt()));
    }

    public int expire(Instant cutoff) {
        // 결과 저장 중인 행의 잠금을 기다리지 않도록 잠긴 행은 건너뛴다. 대기가 없으면 complete와 데드락 순환이 생기지 않는다.
        List<Long> expiredIds = jdbcTemplate.queryForList("""
                SELECT id FROM order_logs
                WHERE status='PROCESSING' AND processing_started_at <= ?
                FOR UPDATE SKIP LOCKED
                """, Long.class, Timestamp.from(cutoff));
        if (expiredIds.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", Collections.nCopies(expiredIds.size(), "?"));
        return jdbcTemplate.update("""
                UPDATE order_logs SET status='UNKNOWN', error_code='ORDER_RESULT_UNKNOWN'
                WHERE status='PROCESSING' AND id IN (%s)
                """.formatted(placeholders), expiredIds.toArray());
    }
}
