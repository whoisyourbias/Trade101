ALTER TABLE stock_chart_generations
    ADD COLUMN base_write_revision BIGINT,
    ADD COLUMN bar_copy_cursor DATETIME(6),
    ADD COLUMN coverage_copy_cursor DATETIME(6),
    ADD COLUMN bar_copy_done BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE stock_chart_maintenance_jobs
    ADD COLUMN last_failure_at DATETIME(6);
