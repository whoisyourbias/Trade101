CREATE TABLE order_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    idempotency_key CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_content JSON NOT NULL,
    kiwoom_order_no VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    status VARCHAR(16) NOT NULL,
    error_code VARCHAR(64) NULL,
    created_at DATETIME(6) NOT NULL,
    processing_started_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_order_logs_member FOREIGN KEY (member_id) REFERENCES members (id),
    CONSTRAINT uq_order_logs_member_key UNIQUE (member_id, idempotency_key),
    INDEX ix_order_logs_status_started_at (status, processing_started_at)
);
