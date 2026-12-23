CREATE TABLE learning_reports (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    last_completion_id BIGINT NOT NULL,
    last_quiz_attempt_id BIGINT NULL,
    format_version INT NOT NULL,
    evaluation JSON NOT NULL,
    narrative JSON NOT NULL,
    generated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_learning_reports_member UNIQUE (member_id),
    CONSTRAINT fk_learning_reports_member FOREIGN KEY (member_id) REFERENCES members (id),
    CONSTRAINT fk_learning_reports_last_completion FOREIGN KEY (last_completion_id)
        REFERENCES tutorial_completions (id),
    CONSTRAINT fk_learning_reports_last_quiz_attempt FOREIGN KEY (last_quiz_attempt_id)
        REFERENCES quiz_attempts (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE learning_report_generations (
    member_id BIGINT NOT NULL,
    started_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_id),
    CONSTRAINT fk_learning_report_generations_member FOREIGN KEY (member_id) REFERENCES members (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
