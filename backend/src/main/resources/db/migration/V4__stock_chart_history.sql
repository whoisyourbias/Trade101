CREATE TABLE stock_chart_series (
    id BIGINT NOT NULL AUTO_INCREMENT,
    source_environment VARCHAR(128) NOT NULL,
    market VARCHAR(8) NOT NULL,
    stock_code VARCHAR(24) NOT NULL,
    interval_code VARCHAR(8) NOT NULL,
    adjustment_mode VARCHAR(8) NOT NULL,
    basis_date_key INT NOT NULL,
    active_generation BIGINT NOT NULL DEFAULT 1,
    write_revision BIGINT NOT NULL DEFAULT 0,
    next_check_at DATETIME(6),
    last_checked_at DATETIME(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_stock_chart_series_identity UNIQUE
        (source_environment, market, stock_code, interval_code, adjustment_mode, basis_date_key)
);

CREATE TABLE stock_chart_generations (
    series_id BIGINT NOT NULL,
    generation BIGINT NOT NULL,
    state VARCHAR(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    correction_from_at DATETIME(6),
    correction_through_at DATETIME(6),
    progress_at DATETIME(6),
    PRIMARY KEY (series_id, generation),
    KEY ix_stock_chart_generation_state (state, series_id, generation),
    CONSTRAINT fk_stock_chart_generations_series FOREIGN KEY (series_id) REFERENCES stock_chart_series (id)
);

CREATE TABLE stock_chart_bars (
    series_id BIGINT NOT NULL,
    generation BIGINT NOT NULL,
    starts_at_utc DATETIME(6) NOT NULL,
    open_price DECIMAL(20,6) NOT NULL,
    high_price DECIMAL(20,6) NOT NULL,
    low_price DECIMAL(20,6) NOT NULL,
    close_price DECIMAL(20,6) NOT NULL,
    volume BIGINT NOT NULL,
    source_checked_at DATETIME(6) NOT NULL,
    PRIMARY KEY (series_id, generation, starts_at_utc),
    CONSTRAINT fk_stock_chart_bars_generation FOREIGN KEY (series_id, generation)
        REFERENCES stock_chart_generations (series_id, generation),
    CONSTRAINT ck_stock_chart_bars_values CHECK
        (volume >= 0 AND low_price >= 0 AND high_price >= GREATEST(open_price, close_price, low_price)
        AND low_price <= LEAST(open_price, close_price))
);

CREATE TABLE stock_chart_coverage (
    series_id BIGINT NOT NULL,
    generation BIGINT NOT NULL,
    from_utc DATETIME(6) NOT NULL,
    through_exclusive_utc DATETIME(6) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    source_checked_at DATETIME(6) NOT NULL,
    PRIMARY KEY (series_id, generation, from_utc),
    CONSTRAINT fk_stock_chart_coverage_generation FOREIGN KEY (series_id, generation)
        REFERENCES stock_chart_generations (series_id, generation),
    CONSTRAINT ck_stock_chart_coverage_range CHECK (through_exclusive_utc > from_utc),
    CONSTRAINT ck_stock_chart_coverage_kind CHECK (kind IN ('COMPLETE', 'NO_TRADE'))
);
