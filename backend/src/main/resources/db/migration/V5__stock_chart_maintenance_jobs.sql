CREATE TABLE stock_chart_maintenance_jobs (
    series_id BIGINT NOT NULL,
    job_kind VARCHAR(16) NOT NULL,
    scan_from_utc DATETIME(6),
    next_attempt_at DATETIME(6) NOT NULL,
    lease_until DATETIME(6),
    lease_token VARCHAR(36),
    PRIMARY KEY (series_id, job_kind),
    KEY ix_stock_chart_maintenance_due (next_attempt_at, lease_until),
    CONSTRAINT fk_stock_chart_maintenance_series FOREIGN KEY (series_id) REFERENCES stock_chart_series (id)
);
