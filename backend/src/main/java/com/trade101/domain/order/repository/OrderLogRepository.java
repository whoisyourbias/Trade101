package com.trade101.domain.order.repository;

import com.trade101.domain.order.entity.OrderLog;
import com.trade101.domain.order.entity.OrderLog.Status;
import com.trade101.global.error.ErrorCode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class OrderLogRepository {
    private static final RowMapper<OrderLog> ROW = (rs, row) -> new OrderLog(rs.getLong("id"),
            rs.getLong("member_id"), rs.getString("request_id"), rs.getString("idempotency_key"),
            rs.getString("request_content"), rs.getString("kiwoom_order_no"), Status.valueOf(rs.getString("status")),
            rs.getString("error_code") == null ? null : ErrorCode.valueOf(rs.getString("error_code")),
            rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("processing_started_at").toInstant());
    private final JdbcTemplate jdbc;

    public OrderLogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(long memberId, String key, String requestId, String content, Instant now) {
        jdbc.update("""
                INSERT INTO order_logs(member_id, idempotency_key, request_id, request_content, status,
                    created_at, processing_started_at) VALUES (?, ?, ?, ?, 'PROCESSING', ?, ?)
                """, memberId, key, requestId, content, Timestamp.from(now), Timestamp.from(now));
    }

    public Optional<OrderLog> find(long memberId, String key) {
        return jdbc.query("SELECT * FROM order_logs WHERE member_id=? AND idempotency_key=?", ROW, memberId, key)
                .stream().findFirst();
    }

    public int claim(long id, Instant expectedStartedAt, Instant newStartedAt) {
        return jdbc.update("""
                UPDATE order_logs SET status='PROCESSING', processing_started_at=?, error_code=NULL
                WHERE id=? AND status='NOT_SENT' AND processing_started_at=?
                """, Timestamp.from(newStartedAt), id, Timestamp.from(expectedStartedAt));
    }

    public int complete(OrderLog attempt, Status status, String number, ErrorCode error) {
        String states = status == Status.ACCEPTED || status == Status.REJECTED
                ? "('PROCESSING','UNKNOWN')" : "('PROCESSING')";
        return jdbc.update("""
                UPDATE order_logs SET status=?, kiwoom_order_no=?, error_code=?
                WHERE id=? AND processing_started_at=? AND status IN
                """ + states, status.name(), number, error == null ? null : error.name(),
                attempt.id(), Timestamp.from(attempt.processingStartedAt()));
    }

    public int expire(Instant cutoff) {
        return jdbc.update("""
                UPDATE order_logs SET status='UNKNOWN', error_code='ORDER_RESULT_UNKNOWN'
                WHERE status='PROCESSING' AND processing_started_at <= ?
                """, Timestamp.from(cutoff));
    }
}
