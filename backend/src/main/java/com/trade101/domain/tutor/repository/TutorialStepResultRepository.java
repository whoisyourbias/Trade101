package com.trade101.domain.tutor.repository;

import com.trade101.domain.tutor.sandbox.StepFinalResult;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class TutorialStepResultRepository {
    private static final String INSERT_STEPS = """
            INSERT INTO tutorial_step_results
                (tutorial_completion_id, step_order, step_id, step_type, concept_id, guided, first_try_correct, final_result)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public TutorialStepResultRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<HistoryRow> findHistoryByMemberId(long memberId) {
        return jdbcTemplate.query("""
                SELECT r.*, c.tutorial_id, c.completed_at
                FROM tutorial_step_results r
                JOIN tutorial_completions c ON c.id = r.tutorial_completion_id
                WHERE c.member_id = ?
                ORDER BY c.completed_at, c.id, r.step_order
                """, (row, index) -> new HistoryRow(row.getLong("tutorial_completion_id"),
                row.getString("tutorial_id"), row.getString("step_id"), row.getBoolean("first_try_correct"),
                row.getString("final_result"), row.getTimestamp("completed_at").toInstant()), memberId);
    }

    public record HistoryRow(long completionId, String tutorialId, String stepId, boolean firstTryCorrect,
                             String finalResult, Instant completedAt) {
    }

    public void saveAll(long completionId, List<StepFinalResult> steps) {
        List<Object[]> rows = new ArrayList<>(steps.size());
        for (StepFinalResult step : steps) {
            rows.add(new Object[] {completionId, rows.size() + 1, step.stepId(), step.stepType().name(),
                    step.conceptId(), step.guided(), step.firstTryCorrect(), step.finalResult().name()});
        }
        int[] counts = jdbcTemplate.batchUpdate(INSERT_STEPS, rows);
        if (counts.length != rows.size()
                || Arrays.stream(counts).anyMatch(count -> count != 1 && count != Statement.SUCCESS_NO_INFO)) {
            throw new IllegalStateException("실습 결과를 모두 저장하지 못했습니다.");
        }
    }
}
