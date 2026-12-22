CREATE TABLE tutorial_step_results (
    tutorial_completion_id BIGINT NOT NULL,
    step_order INT NOT NULL,
    step_id VARCHAR(50) NOT NULL,
    step_type VARCHAR(16) NOT NULL,
    concept_id VARCHAR(50) NOT NULL,
    guided BOOLEAN NOT NULL,
    first_try_correct BOOLEAN NOT NULL,
    final_result VARCHAR(16) NOT NULL,
    PRIMARY KEY (tutorial_completion_id, step_order),
    CONSTRAINT uq_tutorial_step_results_completion_step UNIQUE (tutorial_completion_id, step_id),
    CONSTRAINT fk_tutorial_step_results_completion FOREIGN KEY (tutorial_completion_id)
        REFERENCES tutorial_completions (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CHECK (step_order > 0),
    CHECK (step_type IN ('ACTION', 'ANSWER')),
    CHECK (guided IN (0, 1)),
    CHECK (first_try_correct IN (0, 1)),
    CHECK (final_result IN ('CORRECT', 'EXHAUSTED')),
    CHECK (final_result <> 'EXHAUSTED' OR first_try_correct = 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
