CREATE TABLE tutorial_completions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    tutorial_id VARCHAR(50) NOT NULL,
    first_try_correct_count INT NOT NULL,
    exhausted_count INT NOT NULL,
    completed_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_tutorial_completions_member FOREIGN KEY (member_id) REFERENCES members (id),
    INDEX ix_tutorial_completions_member_tutorial (member_id, tutorial_id)
);

CREATE TABLE quiz_attempts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tutorial_completion_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    tutorial_id VARCHAR(50) NOT NULL,
    score INT NOT NULL,
    question_count INT NOT NULL,
    passed BOOLEAN NOT NULL,
    submitted_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_quiz_attempts_tutorial_completion FOREIGN KEY (tutorial_completion_id) REFERENCES tutorial_completions (id),
    CONSTRAINT fk_quiz_attempts_member FOREIGN KEY (member_id) REFERENCES members (id),
    CONSTRAINT uq_quiz_attempts_tutorial_completion_id UNIQUE (tutorial_completion_id),
    INDEX ix_quiz_attempts_member_tutorial_submitted_at (member_id, tutorial_id, submitted_at)
);

CREATE TABLE quiz_attempt_answers (
    quiz_attempt_id BIGINT NOT NULL,
    question_id VARCHAR(50) NOT NULL,
    choice_id VARCHAR(50) NOT NULL,
    correct BOOLEAN NOT NULL,
    concept_id VARCHAR(50) NOT NULL,
    PRIMARY KEY (quiz_attempt_id, question_id),
    CONSTRAINT fk_quiz_attempt_answers_quiz_attempt FOREIGN KEY (quiz_attempt_id) REFERENCES quiz_attempts (id)
);
