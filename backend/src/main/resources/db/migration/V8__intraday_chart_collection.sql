ALTER TABLE stock_chart_generations
    ADD COLUMN intraday_basis_date INT NULL;

ALTER TABLE stock_chart_bars
    ADD COLUMN confirmation_source VARCHAR(8) NOT NULL DEFAULT 'REST',
    ADD CONSTRAINT ck_stock_chart_confirmation_source CHECK (confirmation_source IN ('REST', 'LIVE'));

CREATE TABLE stock_chart_collection_progress (
    series_id BIGINT NOT NULL,
    trading_day DATE NOT NULL,
    approval_epoch CHAR(36) NOT NULL,
    joined_at_utc DATETIME(6) NOT NULL,
    observed_through_utc DATETIME(6) NOT NULL,
    confirmed_through_utc DATETIME(6) NULL,
    cumulative_volume BIGINT NULL,
    active BOOLEAN NOT NULL,
    PRIMARY KEY (series_id, trading_day),
    CONSTRAINT fk_stock_chart_collection_progress_series FOREIGN KEY (series_id) REFERENCES stock_chart_series (id)
);

CREATE TABLE stock_chart_collection_gaps (
    id BIGINT NOT NULL AUTO_INCREMENT,
    series_id BIGINT NOT NULL,
    trading_day DATE NOT NULL,
    from_utc DATETIME(6) NOT NULL,
    through_utc DATETIME(6) NOT NULL,
    next_attempt_at DATETIME(6) NOT NULL,
    lease_token CHAR(36) NULL,
    lease_until DATETIME(6) NULL,
    PRIMARY KEY (id),
    KEY ix_stock_chart_collection_gaps_series (series_id, trading_day, from_utc),
    KEY ix_stock_chart_collection_gaps_due (next_attempt_at, lease_until, id),
    CONSTRAINT fk_stock_chart_collection_gaps_series FOREIGN KEY (series_id) REFERENCES stock_chart_series (id),
    CONSTRAINT ck_stock_chart_collection_gap_range CHECK (from_utc < through_utc)
);
