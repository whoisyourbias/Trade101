CREATE TABLE stock_chart_close_evidence (
    series_id BIGINT NOT NULL,
    generation BIGINT NOT NULL,
    session_close_at DATETIME(6) NOT NULL,
    verified_from_utc DATETIME(6) NOT NULL,
    complete BOOLEAN NOT NULL,
    PRIMARY KEY (series_id, generation, session_close_at),
    CONSTRAINT fk_stock_chart_close_series FOREIGN KEY (series_id) REFERENCES stock_chart_series (id)
);
