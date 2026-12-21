package com.trade101.domain.tutor.repository;

import com.trade101.domain.tutor.sandbox.StepFinalResult;
import java.util.ArrayList;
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

    public void saveAll(long completionId, List<StepFinalResult> steps) {
        List<Object[]> rows = new ArrayList<>(steps.size());
        for (StepFinalResult step : steps) {
            rows.add(new Object[] {completionId, rows.size() + 1, step.stepId(), step.stepType().name(),
                    step.conceptId(), step.guided(), step.firstTryCorrect(), step.finalResult().name()});
        }
        jdbcTemplate.batchUpdate(INSERT_STEPS, rows);
    }
}
