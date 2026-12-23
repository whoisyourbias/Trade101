package com.trade101.domain.tutor.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class LearningReportGenerationRepository {
    private final JdbcTemplate jdbcTemplate;

    public LearningReportGenerationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean tryAcquire(long memberId, Instant now) {
        try {
            jdbcTemplate.update("INSERT INTO learning_report_generations (member_id, started_at) VALUES (?, ?)",
                    memberId, timestamp(now));
            return true;
        } catch (DuplicateKeyException exception) {
            return false;
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<Instant> findStartedAt(long memberId) {
        return jdbcTemplate.query("SELECT started_at FROM learning_report_generations WHERE member_id = ?",
                (row, index) -> row.getTimestamp("started_at").toInstant(), memberId).stream().findFirst();
    }

    public int takeOverExpired(long memberId, Instant readStartedAt, Instant now) {
        return jdbcTemplate.update("""
                UPDATE learning_report_generations SET started_at = ?
                WHERE member_id = ? AND started_at = ? AND started_at <= ?
                """, timestamp(now), memberId, timestamp(readStartedAt), timestamp(now.minusSeconds(120)));
    }

    public void release(long memberId, Instant startedAt) {
        jdbcTemplate.update("DELETE FROM learning_report_generations WHERE member_id = ? AND started_at = ?",
                memberId, timestamp(startedAt));
    }

    private Timestamp timestamp(Instant instant) {
        // DATETIME(6)보다 세밀한 나노초가 반올림되면 권한 해제 조건이 달라질 수 있다.
        return Timestamp.from(instant.truncatedTo(ChronoUnit.MICROS));
    }
}
