package com.trade101.domain.stock.repository;

import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.entity.StockChartSeries;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.global.observability.StockChartTrace;
import java.util.UUID;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class StockChartHistoryRepository {
    private static final int BARS_PER_INSERT = 192;
    static final String WINDOW_SQL = """
            SELECT starts_at_utc, open_price, high_price, low_price, close_price, volume, source_checked_at, confirmation_source
            FROM stock_chart_bars AS bar
            WHERE series_id = ? AND generation = ? AND starts_at_utc >= ? AND starts_at_utc < ?
            AND NOT EXISTS (
                SELECT 1 FROM stock_chart_generations AS gen
                WHERE gen.series_id = bar.series_id AND gen.generation = bar.generation
                    AND starts_at_utc >= gen.correction_from_at AND starts_at_utc < gen.correction_through_at)
            ORDER BY starts_at_utc DESC LIMIT ?
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate read;
    private final TransactionTemplate write;

    StockChartHistoryRepository(ObjectProvider<JdbcTemplate> provider) {
        jdbc = provider.getIfAvailable();
        if (jdbc == null) {
            read = null;
            write = null;
        } else {
            var manager = new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())) {
                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {
                    long startedAt = System.nanoTime();
                    try {
                        super.doBegin(transaction, definition);
                    } finally {
                        StockChartTrace.phase("db_connection_and_transaction_begin", startedAt);
                    }
                }

                @Override
                protected void doCommit(DefaultTransactionStatus status) {
                    long startedAt = System.nanoTime();
                    try {
                        super.doCommit(status);
                    } finally {
                        StockChartTrace.phase("db_commit", startedAt);
                    }
                }
            };
            write = new TransactionTemplate(manager);
            read = new TransactionTemplate(manager);
            read.setReadOnly(true);
            read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        }
    }

    public boolean available() {
        return jdbc != null;
    }

    public Window window(StockChartSeries key, Instant from, Instant through, int limit) {
        if (!available() || !from.isBefore(through)) {
            return Window.empty();
        }
        return readSnapshot(key, from, through, limit, "db_read_sql", false).window();
    }

    public VersionedWindow pageWindow(StockChartSeries key, Instant from, Instant through, int limit) {
        return readSnapshot(key, from, through, limit, "db_read_sql", true);
    }

    public VersionedWindow versionedWindow(StockChartSeries key, Instant from, Instant through, int limit) {
        return readSnapshot(key, from, through, limit, "db_replay_read_sql", false);
    }

    private VersionedWindow readSnapshot(StockChartSeries key, Instant from, Instant through, int limit, String phase,
            boolean pageOnly) {
        if (!available()) {
            return new VersionedWindow(Version.empty(), Window.empty());
        }
        return read.execute(status -> measured(phase, () -> {
            var state = seriesState(key);
            if (state == null) {
                return new VersionedWindow(Version.empty(), Window.empty());
            }
            var version = state.version();
            var series = new Series(state.id(), version.generation());
            var window = from.isBefore(through)
                    ? readWindow(series, version.correction(), from, through, limit, pageOnly) : Window.empty();
            return new VersionedWindow(version, window);
        }));
    }

    private Window readWindow(Series series, StockChartCoverage.Range correction, Instant from, Instant through,
            int limit, boolean pageOnly) {
        var rows = jdbc.query(WINDOW_SQL, (rs, row) -> new StockChartBar(instant(rs.getObject(1, LocalDateTime.class)),
                        rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
                        rs.getLong(6), instant(rs.getObject(7, LocalDateTime.class)), StockChartBar.Source.valueOf(rs.getString(8))),
                series.id(), series.generation(), utc(from), utc(through), limit);
        // 역순 한도까지 읽었다면 마지막 행보다 오래된 구간은 다음 탐색에서만 필요하다.
        var lower = pageOnly && !rows.isEmpty() && rows.size() == limit ? rows.get(rows.size() - 1).start() : from;
        var covered = coverage(series, lower, through);
        return new Window(rows, correction == null ? covered : without(covered, correction));
    }

    public void save(StockChartSeries key, List<StockChartBar> bars, StockChartCoverage span) {
        save(key, bars, span, -1);
    }

    public void save(StockChartSeries key, List<StockChartBar> bars, StockChartCoverage span, long expectedGeneration) {
        save(key, bars, span, expectedGeneration, null);
    }

    public long save(StockChartSeries key, List<StockChartBar> bars, StockChartCoverage span, long expectedGeneration,
            java.util.function.Supplier<Instant> retention) {
        if (!available() || bars.isEmpty() && span == null) {
            return 0;
        }
        return Objects.requireNonNull(write.execute(status -> measured("db_write_sql", () -> {
            var series = ensureSeries(key);
            if (expectedGeneration > 0 && expectedGeneration != series.generation()) {
                return 0L;
            }
            Instant cutoff = retention == null ? null : retention.get();
            var pendingCorrection = correction(series);
            var retained = bars.stream()
                    .filter(bar -> cutoff == null || !bar.start().isBefore(cutoff))
                    .filter(bar -> pendingCorrection == null || !within(bar.start(), pendingCorrection)).toList();
            saveBars(series, retained);
            if (span != null && (cutoff == null || cutoff.isBefore(span.through()))) {
                var eligible = cutoff != null && span.from().isBefore(cutoff)
                        ? new StockChartCoverage(cutoff, span.through(), span.kind(), span.checkedAt()) : span;
                var publishable = pendingCorrection == null ? List.of(eligible) : without(List.of(eligible), pendingCorrection);
                publishable.forEach(part -> saveCoverage(series, part));
            }
            jdbc.update("UPDATE stock_chart_series SET write_revision = write_revision + 1 WHERE id = ?", series.id());
            return series.generation();
        })));
    }

    private Series ensureSeries(StockChartSeries key) {
        jdbc.update("""
                INSERT INTO stock_chart_series
                    (source_environment, market, stock_code, interval_code, adjustment_mode, basis_date_key)
                VALUES (?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE id = id
                """, keyArgs(key));
        var series = Objects.requireNonNull(series(key, true));
        jdbc.update("""
                INSERT INTO stock_chart_generations (series_id, generation, state, created_at)
                VALUES (?, ?, 'ACTIVE', UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE generation = generation
                """, series.id(), series.generation());
        return series;
    }

    private static <T> T measured(String phase, java.util.function.Supplier<T> sql) {
        long startedAt = System.nanoTime();
        try {
            return sql.get();
        } finally {
            StockChartTrace.phase(phase, startedAt);
        }
    }

    private void saveBars(Series series, List<StockChartBar> bars) {
        // JDBC 배치도 드라이버 설정에 따라 봉마다 왕복하므로 한 문장에 묶는 행 수를 제한한다.
        for (int offset = 0; offset < bars.size(); offset += BARS_PER_INSERT) {
            var page = bars.subList(offset, Math.min(offset + BARS_PER_INSERT, bars.size()));
            var values = String.join(", ", Collections.nCopies(page.size(), "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"));
            jdbc.update("""
                    INSERT INTO stock_chart_bars (series_id, generation, starts_at_utc, open_price, high_price,
                        low_price, close_price, volume, source_checked_at, confirmation_source)
                    VALUES %1$s AS incoming
                    ON DUPLICATE KEY UPDATE
                        open_price = IF(%2$s, incoming.open_price, stock_chart_bars.open_price),
                        high_price = IF(%2$s, incoming.high_price, stock_chart_bars.high_price),
                        low_price = IF(%2$s, incoming.low_price, stock_chart_bars.low_price),
                        close_price = IF(%2$s, incoming.close_price, stock_chart_bars.close_price),
                        volume = IF(%2$s, incoming.volume, stock_chart_bars.volume),
                        source_checked_at = IF(%2$s, incoming.source_checked_at, stock_chart_bars.source_checked_at),
                        confirmation_source = IF(incoming.confirmation_source = 'REST', 'REST', stock_chart_bars.confirmation_source)
                    """.formatted(values, """
                        (incoming.confirmation_source = stock_chart_bars.confirmation_source
                                AND incoming.source_checked_at >= stock_chart_bars.source_checked_at
                            OR incoming.confirmation_source = 'REST' AND stock_chart_bars.confirmation_source = 'LIVE')
                        """), ps -> {
                        int index = 1;
                        for (var bar : page) {
                            ps.setLong(index++, series.id());
                            ps.setLong(index++, series.generation());
                            ps.setObject(index++, utc(bar.start()));
                            ps.setBigDecimal(index++, bar.open());
                            ps.setBigDecimal(index++, bar.high());
                            ps.setBigDecimal(index++, bar.low());
                            ps.setBigDecimal(index++, bar.close());
                            ps.setLong(index++, bar.volume());
                            ps.setObject(index++, utc(bar.checkedAt()));
                            ps.setString(index++, bar.source().name());
                        }
                    });
        }
    }

    private void saveCoverage(Series series, StockChartCoverage incoming) {
        var overlapping = jdbc.query("""
                SELECT from_utc, through_exclusive_utc, kind, source_checked_at
                FROM stock_chart_coverage
                WHERE series_id = ? AND generation = ? AND from_utc <= ? AND through_exclusive_utc >= ?
                ORDER BY from_utc
                """, (rs, row) -> mapCoverage(rs),
                series.id(), series.generation(), utc(incoming.through()), utc(incoming.from()));
        var incomingRange = new StockChartCoverage.Range(incoming.from(), incoming.through());
        var newerConflicts = overlapping.stream().filter(old -> old.kind() != incoming.kind()
                && old.checkedAt().isAfter(incoming.checkedAt())
                && old.from().isBefore(incoming.through()) && incoming.from().isBefore(old.through())).toList();
        if (!newerConflicts.isEmpty()) {
            var slices = List.of(incoming);
            for (var old : newerConflicts) {
                slices = without(slices, new StockChartCoverage.Range(old.from(), old.through()));
            }
            slices.forEach(slice -> saveCoverage(series, slice));
            return;
        }
        Instant from = incoming.from();
        Instant through = incoming.through();
        Instant checked = incoming.checkedAt();
        for (var old : overlapping) {
            if (old.kind() != incoming.kind()) {
                if (old.from().isBefore(incoming.through()) && incoming.from().isBefore(old.through())) {
                    deleteCoverage(series, old.from());
                    without(List.of(old), incomingRange).forEach(part -> insertCoverage(series, part));
                }
                continue;
            }
            from = old.from().isBefore(from) ? old.from() : from;
            through = old.through().isAfter(through) ? old.through() : through;
            checked = old.checkedAt().isAfter(checked) ? old.checkedAt() : checked;
            deleteCoverage(series, old.from());
        }
        insertCoverage(series, new StockChartCoverage(from, through, incoming.kind(), checked));
    }

    private void deleteCoverage(Series series, Instant from) {
        jdbc.update("DELETE FROM stock_chart_coverage WHERE series_id = ? AND generation = ? AND from_utc = ?",
                series.id(), series.generation(), utc(from));
    }

    private void insertCoverage(Series series, StockChartCoverage span) {
        jdbc.update("""
                INSERT INTO stock_chart_coverage
                    (series_id, generation, from_utc, through_exclusive_utc, kind, source_checked_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, series.id(), series.generation(), utc(span.from()), utc(span.through()), span.kind().name(),
                utc(span.checkedAt()));
    }

    private List<StockChartCoverage> coverage(Series series, Instant from, Instant through) {
        // 같은 세대의 검증 구간은 겹치지 않아 하한을 포함할 수 있는 직전 구간은 하나뿐이다.
        return jdbc.query("""
                SELECT from_utc, through_exclusive_utc, kind, source_checked_at
                FROM stock_chart_coverage
                WHERE series_id = ? AND generation = ?
                  AND from_utc >= COALESCE((SELECT MAX(from_utc) FROM stock_chart_coverage
                        WHERE series_id = ? AND generation = ? AND from_utc <= ?), ?)
                  AND from_utc < ? AND through_exclusive_utc > ?
                ORDER BY from_utc
                """, (rs, row) -> mapCoverage(rs), series.id(), series.generation(),
                series.id(), series.generation(), utc(from), utc(from), utc(through), utc(from));
    }

    private StockChartCoverage mapCoverage(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new StockChartCoverage(instant(rs.getObject(1, LocalDateTime.class)),
                instant(rs.getObject(2, LocalDateTime.class)), StockChartCoverage.Kind.valueOf(rs.getString(3)),
                instant(rs.getObject(4, LocalDateTime.class)));
    }

    private Series series(StockChartSeries key, boolean lock) {
        String sql = """
                SELECT id, active_generation FROM stock_chart_series
                WHERE source_environment = ? AND market = ? AND stock_code = ? AND interval_code = ?
                    AND adjustment_mode = ? AND basis_date_key = ?
                """;
        return jdbc.query(sql + (lock ? " FOR UPDATE" : ""),
                rs -> rs.next() ? new Series(rs.getLong(1), rs.getLong(2)) : null, keyArgs(key));
    }

    public enum SharedWrite { ACCEPTED, HELD, REPLACED }

    public void seedSharedIntraday(StockChartSeries shared, Instant cutoff, Instant through) {
        write.executeWithoutResult(status -> {
            var target = ensureSeries(shared);
            if (sharedBasis(target) != null) {
                return;
            }
            var legacy = jdbc.query("""
                    SELECT s.id, s.active_generation, s.basis_date_key FROM stock_chart_series s
                    WHERE s.source_environment=? AND s.market=? AND s.stock_code=? AND s.interval_code=?
                        AND s.adjustment_mode=? AND s.basis_date_key>0
                        AND EXISTS (SELECT 1 FROM stock_chart_coverage c WHERE c.series_id=s.id
                            AND c.generation=s.active_generation AND c.through_exclusive_utc>? AND c.from_utc<?)
                    ORDER BY s.basis_date_key DESC LIMIT 1 FOR UPDATE
                    """, rs -> rs.next() ? new LegacySeries(new Series(rs.getLong(1), rs.getLong(2)), rs.getInt(3)) : null,
                    shared.sourceEnvironment(), shared.market(), shared.code(), shared.interval().name(),
                    shared.adjustmentMode(), utc(cutoff), utc(through));
            if (legacy == null || correction(legacy.series) != null) {
                return;
            }
            var snapshot = readWindow(legacy.series, null, cutoff, through, 10000, false);
            saveVerifiedIntraday(target, snapshot.rows(), snapshot.coverage(), legacy.basis, cutoff, through);
        });
    }

    public SharedWrite saveSharedIntraday(StockChartSeries shared, StockChartSeries provider, List<StockChartBar> bars,
            StockChartCoverage span, long expectedGeneration, Instant cutoff, Instant now, boolean adjustmentReported) {
        if (span == null || !cutoff.isBefore(now)) {
            return SharedWrite.HELD;
        }
        return write.execute(status -> {
            var active = ensureSeries(shared);
            if (expectedGeneration > 0 && active.generation() != expectedGeneration) {
                return SharedWrite.HELD;
            }
            var basis = sharedBasis(active);
            if (basis == null) {
                saveVerifiedIntraday(active, bars, List.of(span), provider.basisDateKey(), cutoff, now);
                return SharedWrite.ACCEPTED;
            }

            var existing = readWindow(active, null, cutoff, now, 10000, false);
            long equal = 0;
            boolean different = false;
            var incoming = new java.util.HashMap<Instant, StockChartBar>();
            bars.forEach(bar -> incoming.put(bar.start(), bar));
            for (var bar : existing.rows()) {
                if (!within(bar.start(), new StockChartCoverage.Range(span.from(), span.through()))) {
                    continue;
                }
                var replacement = incoming.get(bar.start());
                if (replacement == null || !sameValues(bar, replacement)) {
                    different = true;
                    break;
                }
                equal++;
            }
            if (!different) {
                var existingStarts = existing.rows().stream().map(StockChartBar::start)
                        .collect(java.util.stream.Collectors.toSet());
                different = bars.stream().anyMatch(bar -> !existingStarts.contains(bar.start())
                        && existing.coverage().stream().anyMatch(covered ->
                                !bar.start().isBefore(covered.from()) && bar.start().isBefore(covered.through())));
            }
            if (!different && StockChartCoverage.missing(span.from(), span.through(), existing.coverage()).isEmpty()) {
                return SharedWrite.ACCEPTED;
            }
            if (!adjustmentReported && !different && (basis == provider.basisDateKey() || equal >= 2)) {
                saveVerifiedIntraday(active, bars, List.of(span), provider.basisDateKey(), cutoff, now);
                return SharedWrite.ACCEPTED;
            }

            var staged = ensureSeries(provider);
            saveVerifiedIntraday(staged, bars, List.of(span), provider.basisDateKey(), cutoff, now);
            var candidate = readWindow(staged, null, cutoff, now, 10000, false);
            var allCovered = existing.coverage().stream().allMatch(covered -> StockChartCoverage.missing(
                    covered.from().isBefore(cutoff) ? cutoff : covered.from(),
                    covered.through().isAfter(now) ? now : covered.through(), candidate.coverage()).isEmpty());
            if (!allCovered || candidate.coverage().isEmpty()) {
                return SharedWrite.HELD;
            }
            long generation = jdbc.queryForObject(
                    "SELECT COALESCE(MAX(generation),0)+1 FROM stock_chart_generations WHERE series_id=?",
                    Long.class, active.id());
            jdbc.update("""
                    INSERT INTO stock_chart_generations (series_id, generation, state, created_at)
                    VALUES (?, ?, 'ACTIVE', ?)
                    """, active.id(), generation, utc(now));
            saveVerifiedIntraday(new Series(active.id(), generation), candidate.rows(), candidate.coverage(),
                    provider.basisDateKey(), cutoff, now);
            jdbc.update("UPDATE stock_chart_series SET active_generation=? WHERE id=?", generation, active.id());
            jdbc.update("UPDATE stock_chart_generations SET state='REPLACED' WHERE series_id=? AND generation=?",
                    active.id(), active.generation());
            return SharedWrite.REPLACED;
        });
    }

    private void saveVerifiedIntraday(Series series, List<StockChartBar> bars, List<StockChartCoverage> spans,
            int providerBasis, Instant cutoff, Instant through) {
        saveBars(series, bars.stream().filter(bar -> !bar.start().isBefore(cutoff) && bar.start().isBefore(through)
                && spans.stream().anyMatch(span -> !bar.start().isBefore(span.from()) && bar.start().isBefore(span.through())))
                .toList());
        for (var span : spans) {
            var lower = span.from().isBefore(cutoff) ? cutoff : span.from();
            var upper = span.through().isAfter(through) ? through : span.through();
            if (lower.isBefore(upper)) {
                saveCoverage(series, new StockChartCoverage(lower, upper, span.kind(), span.checkedAt()));
            }
        }
        jdbc.update("UPDATE stock_chart_generations SET intraday_basis_date=? WHERE series_id=? AND generation=?",
                providerBasis, series.id(), series.generation());
        jdbc.update("UPDATE stock_chart_series SET write_revision=write_revision+1 WHERE id=?", series.id());
    }

    private Integer sharedBasis(Series series) {
        return jdbc.queryForObject("""
                SELECT intraday_basis_date FROM stock_chart_generations WHERE series_id=? AND generation=?
                """, Integer.class, series.id(), series.generation());
    }

    private static boolean sameValues(StockChartBar first, StockChartBar second) {
        return first.open().equals(second.open()) && first.high().equals(second.high())
                && first.low().equals(second.low()) && first.close().equals(second.close())
                && first.volume() == second.volume();
    }

    private record LegacySeries(Series series, int basis) {}

    public record CollectionCheckpoint(StockChartSeries key, LocalDate day, UUID epoch,
            Instant joined, Instant confirmed) {}

    public record CollectionGap(long id, StockChartSeries key, LocalDate day, Instant from, Instant through,
            long generation, String token) {}

    public void beginCollection(StockChartSeries key, LocalDate day, UUID epoch, Instant joined, Instant observed) {
        write.executeWithoutResult(status -> {
            var series = ensureSeries(key);
            jdbc.update("""
                    INSERT INTO stock_chart_collection_progress
                        (series_id, trading_day, approval_epoch, joined_at_utc, observed_through_utc, active)
                    VALUES (?, ?, ?, ?, ?, TRUE) AS incoming ON DUPLICATE KEY UPDATE
                        approval_epoch=incoming.approval_epoch, joined_at_utc=incoming.joined_at_utc,
                        observed_through_utc=incoming.observed_through_utc,
                        confirmed_through_utc=NULL, cumulative_volume=NULL, active=TRUE
                    """, series.id(), day, epoch.toString(), utc(joined), utc(observed));
        });
    }

    public List<CollectionCheckpoint> activeCollection(String environment) {
        return jdbc.query("""
                SELECT s.stock_code, p.trading_day, p.approval_epoch, p.joined_at_utc, p.confirmed_through_utc
                FROM stock_chart_collection_progress p JOIN stock_chart_series s ON s.id=p.series_id
                WHERE s.source_environment=? AND s.interval_code='SECOND' AND p.active
                """, (rs, row) -> {
                    var confirmed = rs.getObject(5, LocalDateTime.class);
                    return new CollectionCheckpoint(StockChartSeries.domestic(environment, rs.getString(1), Interval.SECOND, null),
                            rs.getObject(2, LocalDate.class), UUID.fromString(rs.getString(3)),
                            instant(rs.getObject(4, LocalDateTime.class)), confirmed == null ? null : instant(confirmed));
                }, environment);
    }

    public void endCollection(StockChartSeries key, LocalDate day, UUID epoch, Instant from, Instant through) {
        write.executeWithoutResult(status -> {
            var series = series(key, true);
            if (series == null) {
                return;
            }
            int changed = jdbc.update("""
                    UPDATE stock_chart_collection_progress SET active=FALSE, observed_through_utc=?
                    WHERE series_id=? AND trading_day=? AND approval_epoch=? AND active
                    """, utc(through), series.id(), day, epoch.toString());
            if (changed != 0 && from.isBefore(through)) {
                mergeCollectionGap(series, day, from, through);
            }
        });
    }

    public boolean saveCollected(StockChartSeries key, LocalDate day, UUID epoch, StockChartBar bar,
            Instant through, long cumulative) {
        return Boolean.TRUE.equals(write.execute(status -> {
            var series = series(key, true);
            if (series == null) {
                return false;
            }
            int changed = jdbc.update("""
                    UPDATE stock_chart_collection_progress SET confirmed_through_utc=?, observed_through_utc=?, cumulative_volume=?
                    WHERE series_id=? AND trading_day=? AND approval_epoch=? AND active
                        AND (confirmed_through_utc IS NULL OR confirmed_through_utc<?)
                    """, utc(through), utc(through), cumulative, series.id(), day, epoch.toString(), utc(through));
            if (changed == 0) {
                return false;
            }
            save(key, List.of(bar), new StockChartCoverage(bar.start(), through,
                    StockChartCoverage.Kind.COMPLETE, bar.checkedAt()), series.generation(), null);
            return true;
        }));
    }

    public void enqueueCollectionGap(StockChartSeries key, LocalDate day, Instant from, Instant through) {
        if (from.isBefore(through)) {
            write.executeWithoutResult(status -> mergeCollectionGap(ensureSeries(key), day, from, through));
        }
    }

    private void mergeCollectionGap(Series series, LocalDate day, Instant from, Instant through) {
        var overlaps = jdbc.query("""
                SELECT id, from_utc, through_utc FROM stock_chart_collection_gaps
                WHERE series_id=? AND trading_day=? AND from_utc<=? AND through_utc>=? FOR UPDATE
                """, (rs, row) -> new GapBounds(rs.getLong(1), instant(rs.getObject(2, LocalDateTime.class)),
                        instant(rs.getObject(3, LocalDateTime.class))), series.id(), day, utc(through), utc(from));
        if (overlaps.size() == 1 && !from.isBefore(overlaps.get(0).from()) && !through.isAfter(overlaps.get(0).through())) {
            return;
        }
        for (var overlap : overlaps) {
            from = from.isBefore(overlap.from()) ? from : overlap.from();
            through = through.isAfter(overlap.through()) ? through : overlap.through();
            jdbc.update("DELETE FROM stock_chart_collection_gaps WHERE id=?", overlap.id());
        }
        jdbc.update("""
                INSERT INTO stock_chart_collection_gaps (series_id, trading_day, from_utc, through_utc, next_attempt_at)
                VALUES (?, ?, ?, ?, ?)
                """, series.id(), day, utc(from), utc(through), utc(through));
    }

    private record GapBounds(long id, Instant from, Instant through) {}

    public CollectionGap claimCollectionGap(String environment, Instant now, Instant cutoff) {
        return write.execute(status -> {
            var token = UUID.randomUUID().toString();
            var gap = jdbc.query("""
                    SELECT g.id, s.stock_code, g.trading_day, g.from_utc, g.through_utc, s.active_generation
                    FROM stock_chart_collection_gaps g JOIN stock_chart_series s ON s.id=g.series_id
                    WHERE s.source_environment=? AND g.through_utc>? AND g.next_attempt_at<=?
                        AND (g.lease_until IS NULL OR g.lease_until<=?)
                    ORDER BY g.next_attempt_at, g.id LIMIT 1 FOR UPDATE OF g SKIP LOCKED
                    """, rs -> rs.next() ? new CollectionGap(rs.getLong(1),
                            StockChartSeries.domestic(environment, rs.getString(2), Interval.SECOND, null),
                            rs.getObject(3, LocalDate.class), instant(rs.getObject(4, LocalDateTime.class)),
                            instant(rs.getObject(5, LocalDateTime.class)), rs.getLong(6), token) : null,
                    environment, utc(cutoff), utc(now), utc(now));
            if (gap != null) {
                jdbc.update("UPDATE stock_chart_collection_gaps SET lease_token=?, lease_until=? WHERE id=?",
                        token, utc(now.plusSeconds(30)), gap.id());
            }
            return gap;
        });
    }

    public boolean storeCollectionGap(CollectionGap job, List<StockChartBar> bars, StockChartCoverage verified,
            Instant cutoff, java.time.Clock clock, Duration retry) {
        return Boolean.TRUE.equals(write.execute(status -> {
            var series = series(job.key(), true);
            if (series == null || series.generation() != job.generation()) {
                return false;
            }
            var lease = jdbc.query("""
                    SELECT lease_until FROM stock_chart_collection_gaps WHERE id=? AND lease_token=? FOR UPDATE
                    """, rs -> rs.next() ? instant(rs.getObject(1, LocalDateTime.class)) : null, job.id(), job.token());
            var now = clock.instant();
            if (lease == null || !now.isBefore(lease)) {
                return false;
            }
            var from = job.from().isBefore(cutoff) ? cutoff : job.from();
            if (from.isBefore(job.through())) {
                save(job.key(), bars, verified, series.generation(), () -> cutoff);
                if (!StockChartCoverage.missing(from, job.through(), coverage(series, from, job.through())).isEmpty()) {
                    jdbc.update("""
                            UPDATE stock_chart_collection_gaps SET next_attempt_at=?, lease_token=NULL, lease_until=NULL WHERE id=?
                            """, utc(now.plus(retry)), job.id());
                    return true;
                }
            }
            jdbc.update("DELETE FROM stock_chart_collection_gaps WHERE id=?", job.id());
            return true;
        }));
    }

    public void retryCollectionGap(CollectionGap job, Instant now) {
        jdbc.update("""
                UPDATE stock_chart_collection_gaps SET next_attempt_at=?, lease_token=NULL, lease_until=NULL
                WHERE id=? AND lease_token=? AND lease_until>?
                """, utc(now.plusSeconds(5)), job.id(), job.token(), utc(now));
    }

    public enum MaintenanceKind { CORRECTION, CLOSE }

    public record MaintenanceJob(long id, StockChartSeries key, Instant from, String token, MaintenanceKind kind) {}

    public MaintenanceJob claimMaintenance(String environment, Instant now) {
        return claimMaintenance(environment, now, MaintenanceKind.CORRECTION);
    }

    public void scheduleClosing(String environment, Instant close, Instant cutoff) {
        jdbc.update("""
                INSERT IGNORE INTO stock_chart_maintenance_jobs (series_id, job_kind, scan_from_utc, next_attempt_at)
                SELECT series.id, 'CLOSE', ?, ?
                FROM stock_chart_series AS series
                WHERE series.source_environment = ? AND series.interval_code = 'SECOND'
                  AND EXISTS (SELECT 1 FROM stock_chart_bars AS bar WHERE bar.series_id = series.id
                      AND bar.generation = series.active_generation AND bar.starts_at_utc >= ?)
                  AND NOT EXISTS (SELECT 1 FROM stock_chart_maintenance_jobs AS job
                      WHERE job.series_id = series.id AND job.job_kind = 'CLOSE')
                ORDER BY series.id LIMIT 32
                """, utc(close), utc(close.plusSeconds(60)), environment, utc(cutoff));
    }

    public void scheduleDatedClosing(String environment, Interval interval, java.time.LocalDate basis, Instant close) {
        int basisDateKey = basis.getYear() * 10000 + basis.getMonthValue() * 100 + basis.getDayOfMonth();
        jdbc.update("""
                INSERT IGNORE INTO stock_chart_maintenance_jobs (series_id, job_kind, scan_from_utc, next_attempt_at)
                SELECT series.id, 'CLOSE', ?, ?
                FROM stock_chart_series AS series
                WHERE series.source_environment = ? AND series.interval_code = ? AND series.basis_date_key = ?
                  AND NOT EXISTS (SELECT 1 FROM stock_chart_maintenance_jobs AS job
                      WHERE job.series_id = series.id AND job.job_kind = 'CLOSE')
                ORDER BY series.id LIMIT 32
                """, utc(close), utc(close.plusSeconds(60)), environment, interval.name(), basisDateKey);
    }

    public MaintenanceJob claimMaintenance(String environment, Instant now, MaintenanceKind kind) {
        if (!available()) {
            return null;
        }
        return write.execute(status -> {
            if (kind == MaintenanceKind.CORRECTION) {
                jdbc.update("""
                        INSERT IGNORE INTO stock_chart_maintenance_jobs (series_id, job_kind, next_attempt_at)
                        SELECT series.id, 'CORRECTION', ?
                        FROM stock_chart_series AS series
                        WHERE series.source_environment = ? AND series.interval_code IN ('DAY','WEEK','MONTH')
                            AND NOT EXISTS (SELECT 1 FROM stock_chart_maintenance_jobs AS job
                                WHERE job.series_id = series.id AND job.job_kind = 'CORRECTION')
                        ORDER BY series.id LIMIT 32
                        """, utc(now), environment);
            }
            String token = UUID.randomUUID().toString();
            var job = jdbc.query("""
                    SELECT series.id, series.source_environment, series.market, series.stock_code,
                           series.interval_code, series.adjustment_mode, series.basis_date_key, job.scan_from_utc
                    FROM stock_chart_maintenance_jobs AS job
                    JOIN stock_chart_series AS series ON series.id = job.series_id
                    WHERE job.job_kind = ? AND series.source_environment = ? AND job.next_attempt_at <= ?
                      AND (job.lease_until IS NULL OR job.lease_until <= ?)
                    ORDER BY job.next_attempt_at, job.series_id LIMIT 1 FOR UPDATE SKIP LOCKED
                    """, rs -> {
                        if (!rs.next()) {
                            return null;
                        }
                        var key = new StockChartSeries(rs.getString(2), rs.getString(3), rs.getString(4),
                                Interval.valueOf(rs.getString(5)), rs.getString(6), rs.getInt(7));
                        var cursor = rs.getObject(8, LocalDateTime.class);
                        return new MaintenanceJob(rs.getLong(1), key, cursor == null ? null : instant(cursor), token, kind);
                    }, kind.name(), environment, utc(now), utc(now));
            if (job != null) {
                jdbc.update("""
                        UPDATE stock_chart_maintenance_jobs SET lease_until=?, lease_token=?
                        WHERE series_id=? AND job_kind=?
                        """, utc(now.plusSeconds(30)), token, job.id(), kind.name());
            }
            return job;
        });
    }

    public void finishMaintenance(MaintenanceJob job, Instant next, Instant cursor) {
        updateMaintenance(job, next, cursor, null);
    }

    public void failMaintenance(MaintenanceJob job, Instant now) {
        updateMaintenance(job, now.plusSeconds(60), job.from(), now);
    }

    private void updateMaintenance(MaintenanceJob job, Instant next, Instant cursor, Instant failedAt) {
        jdbc.update("""
                UPDATE stock_chart_maintenance_jobs
                SET next_attempt_at=?, scan_from_utc=?, lease_until=NULL, lease_token=NULL, last_failure_at=?
                WHERE series_id=? AND job_kind=? AND lease_token=?
                """, utc(next), cursor == null ? null : utc(cursor), failedAt == null ? null : utc(failedAt),
                job.id(), job.kind().name(), job.token());
    }

    public void retryCorrection(StockChartSeries key, Instant now) {
        write.executeWithoutResult(status -> {
            var current = series(key, true);
            if (current != null && correction(current) != null) {
                jdbc.update("""
                        UPDATE stock_chart_maintenance_jobs SET next_attempt_at=LEAST(next_attempt_at, ?)
                        WHERE series_id=? AND job_kind='CORRECTION' AND last_failure_at IS NOT NULL
                            AND (lease_until IS NULL OR lease_until<=?)
                        """, utc(now), current.id(), utc(now));
            }
        });
    }

    public boolean closingVerified(StockChartSeries key, Instant close) {
        var current = series(key, false);
        if (current == null) {
            return false;
        }
        var evidence = closeEvidence(current, close);
        return evidence != null && evidence.complete();
    }

    private record CloseEvidence(Instant from, boolean complete) {}

    private CloseEvidence closeEvidence(Series series, Instant close) {
        return jdbc.query("""
                SELECT verified_from_utc, complete FROM stock_chart_close_evidence
                WHERE series_id=? AND generation=? AND session_close_at=?
                """, rs -> rs.next() ? new CloseEvidence(instant(rs.getObject(1, LocalDateTime.class)), rs.getBoolean(2)) : null,
                series.id(), series.generation(), utc(close));
    }

    public boolean recordClosingEvidence(StockChartSeries key, Instant open, Instant close,
            StockChartCoverage span, List<StockChartBar> observed, long generation) {
        return Boolean.TRUE.equals(write.execute(status -> {
            var series = series(key, true);
            if (series == null || series.generation() != generation || correction(series) != null) {
                return false;
            }
            var old = closeEvidence(series, close);
            if (old != null && old.complete()) {
                return true;
            }
            var requiredThrough = old == null ? close.plusSeconds(1) : old.from();
            if (span == null || span.checkedAt().isBefore(close.plusSeconds(60))
                    || span.through().isBefore(requiredThrough) || !span.from().isBefore(requiredThrough)) {
                return false;
            }
            var oldest = span.from().isBefore(open) ? open : span.from();
            boolean complete = !oldest.isAfter(open) || observed.stream().anyMatch(bar ->
                    !bar.start().isBefore(oldest) && bar.start().isBefore(span.through())
                            && !bar.start().isAfter(close) && !bar.checkedAt().isBefore(close.plusSeconds(60)));
            jdbc.update("""
                    INSERT INTO stock_chart_close_evidence (series_id, generation, session_close_at, verified_from_utc, complete)
                    VALUES (?, ?, ?, ?, ?) AS incoming
                    ON DUPLICATE KEY UPDATE verified_from_utc=incoming.verified_from_utc, complete=incoming.complete
                    """, series.id(), series.generation(), utc(close), utc(oldest), complete);
            return complete;
        }));
    }

    public void completeClosing(MaintenanceJob job, List<StockChartBar> bars, StockChartCoverage coverage,
            long generation, Instant now, Instant nextClose, java.util.function.Supplier<Instant> cutoff) {
        write.executeWithoutResult(status -> {
            var owned = jdbc.query("""
                    SELECT series_id FROM stock_chart_maintenance_jobs
                    WHERE series_id=? AND job_kind='CLOSE' AND lease_token=? AND lease_until>?
                    FOR UPDATE
                    """, rs -> { return rs.next(); }, job.id(), job.token(), utc(now));
            if (Boolean.TRUE.equals(owned)) {
                var current = series(job.key(), true);
                if (current == null || current.generation() != generation || correction(current) != null) {
                    throw new IllegalStateException("Public history changed during close confirmation");
                }
                save(job.key(), bars, coverage, generation, cutoff);
                Instant nextAttempt = job.key().interval() != Interval.SECOND ? Instant.parse("9999-01-01T00:00:00Z")
                        : nextClose == null ? now.plusSeconds(86400) : nextClose.plusSeconds(60);
                finishMaintenance(job, nextAttempt, nextClose);
            }
        });
    }

    public List<StockChartBar> maintenanceBars(MaintenanceJob job, StockChartCoverage.Range range, int limit) {
        var start = new MaintenanceJob(job.id(), job.key(), range.from(), job.token(), job.kind());
        return maintenanceBars(start, limit).stream().filter(bar -> within(bar.start(), range)).toList();
    }

    public List<StockChartBar> maintenanceBars(MaintenanceJob job, int limit) {
        var current = series(job.key(), false);
        if (current == null) {
            return List.of();
        }
        var start = job.from() == null ? LocalDateTime.of(1000, 1, 1, 0, 0) : utc(job.from());
        return jdbc.query("""
                SELECT starts_at_utc, open_price, high_price, low_price, close_price, volume, source_checked_at
                FROM stock_chart_bars WHERE series_id=? AND generation=? AND starts_at_utc>=?
                ORDER BY starts_at_utc LIMIT ?
                """, (rs, row) -> new StockChartBar(instant(rs.getObject(1, LocalDateTime.class)),
                        rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
                        rs.getLong(6), instant(rs.getObject(7, LocalDateTime.class))),
                current.id(), current.generation(), start, limit);
    }

    public record Version(long generation, long writeRevision, StockChartCoverage.Range correction, boolean correctionFailed) {
        private static Version empty() {
            return new Version(0, 0, null, false);
        }
    }

    public record VersionedWindow(Version version, Window window) {}

    public Version version(StockChartSeries key) {
        if (!available()) {
            return Version.empty();
        }
        var state = seriesState(key);
        return state == null ? Version.empty() : state.version();
    }

    private record SeriesState(long id, Version version) {}

    private SeriesState seriesState(StockChartSeries key) {
        // SSE 조각마다 정정 여부를 다시 확인한다. 한 SELECT로 같은 시점의 세대와 정정 상태를 읽는다.
        return jdbc.query("""
                SELECT s.active_generation, s.write_revision, g.correction_from_at, g.correction_through_at,
                       j.last_failure_at IS NOT NULL, s.id
                FROM stock_chart_series s
                LEFT JOIN stock_chart_generations g ON g.series_id = s.id AND g.generation = s.active_generation
                LEFT JOIN stock_chart_maintenance_jobs j ON j.series_id = s.id AND j.job_kind = 'CORRECTION'
                WHERE s.source_environment = ? AND s.market = ? AND s.stock_code = ? AND s.interval_code = ?
                    AND s.adjustment_mode = ? AND s.basis_date_key = ?
                """, rs -> {
            if (!rs.next()) {
                return null;
            }
            var from = rs.getObject(3, LocalDateTime.class);
            var range = from == null ? null : new StockChartCoverage.Range(
                    instant(from), instant(rs.getObject(4, LocalDateTime.class)));
            var version = new Version(rs.getLong(1), rs.getLong(2), range, range != null && rs.getBoolean(5));
            return new SeriesState(rs.getLong(6), version);
        }, keyArgs(key));
    }

    private long writeRevision(Series series) {
        return java.util.Objects.requireNonNull(jdbc.queryForObject(
                "SELECT write_revision FROM stock_chart_series WHERE id=?", Long.class, series.id()));
    }

    private boolean within(Instant time, StockChartCoverage.Range range) {
        return !time.isBefore(range.from()) && time.isBefore(range.through());
    }

    private StockChartCoverage.Range correction(Series series) {
        return jdbc.query("""
                SELECT correction_from_at, correction_through_at FROM stock_chart_generations
                WHERE series_id=? AND generation=? AND correction_from_at IS NOT NULL
                """, rs -> rs.next() ? new StockChartCoverage.Range(instant(rs.getObject(1, LocalDateTime.class)),
                        instant(rs.getObject(2, LocalDateTime.class))) : null, series.id(), series.generation());
    }

    public void markCorrection(MaintenanceJob job, StockChartCoverage.Range range, Instant now) {
        write.executeWithoutResult(status -> {
            var current = series(job.key(), true);
            if (current == null || !ownsLease(job, now)) {
                return;
            }
            jdbc.update("""
                    UPDATE stock_chart_generations SET correction_from_at=?, correction_through_at=?, progress_at=?
                    WHERE series_id=? AND generation=?
                    """, utc(range.from()), utc(range.through()), utc(now), current.id(), current.generation());
        });
    }

    public void replaceCorrection(MaintenanceJob job, List<StockChartBar> replacements,
            StockChartCoverage.Range range, Instant now) {
        var expected = version(job.key());
        replaceCorrection(job, replacements, range, now, expected);
    }

    public boolean replaceCorrection(MaintenanceJob job, List<StockChartBar> replacements,
            StockChartCoverage.Range range, Instant now, Version expected) {
        return Boolean.TRUE.equals(write.execute(status -> {
            var current = series(job.key(), true);
            if (current == null || current.generation() != expected.generation()
                    || writeRevision(current) != expected.writeRevision()
                    || !ownsLease(job, now) || !range.equals(correction(current))) {
                return false;
            }
            var preparation = prepareCorrection(current, expected.writeRevision(), now);
            var candidate = preparation.series();
            if (!preparation.barCopyDone() && !copyUnchangedBars(current, preparation, range, now)) {
                return false;
            }
            if (!copyCorrectionCoverage(current, preparation, now)) {
                return false;
            }
            saveBars(candidate, replacements);
            jdbc.update("UPDATE stock_chart_series SET active_generation=?, write_revision=write_revision+1 WHERE id=?",
                    candidate.generation(), current.id());
            jdbc.update("UPDATE stock_chart_generations SET state='ACTIVE' WHERE series_id=? AND generation=?",
                    candidate.id(), candidate.generation());
            jdbc.update("UPDATE stock_chart_generations SET state='REPLACED' WHERE series_id=? AND generation=?",
                    current.id(), current.generation());
            return true;
        }));
    }

    private record Preparation(Series series, long revision, LocalDateTime barCursor, LocalDateTime coverageCursor,
                               boolean barCopyDone) {}

    private Preparation prepareCorrection(Series current, long revision, Instant now) {
        var previous = jdbc.query("""
                SELECT generation, base_write_revision, bar_copy_cursor, coverage_copy_cursor, bar_copy_done
                FROM stock_chart_generations WHERE series_id=? AND state='PREPARING'
                ORDER BY generation DESC LIMIT 1
                """, rs -> {
                    if (!rs.next()) {
                        return null;
                    }
                    return new Preparation(new Series(current.id(), rs.getLong(1)), rs.getLong(2),
                            rs.getObject(3, LocalDateTime.class), rs.getObject(4, LocalDateTime.class), rs.getBoolean(5));
                }, current.id());
        if (previous != null && previous.revision() == revision) {
            return previous;
        }
        if (previous != null) {
            jdbc.update("UPDATE stock_chart_generations SET state='REPLACED' WHERE series_id=? AND generation=?",
                    current.id(), previous.series().generation());
        }
        long next = java.util.Objects.requireNonNull(jdbc.queryForObject(
                "SELECT COALESCE(MAX(generation), 0)+1 FROM stock_chart_generations WHERE series_id=?",
                Long.class, current.id()));
        jdbc.update("""
                INSERT INTO stock_chart_generations (series_id, generation, state, created_at, progress_at, base_write_revision)
                VALUES (?, ?, 'PREPARING', ?, ?, ?)
                """, current.id(), next, utc(now), utc(now), revision);
        return new Preparation(new Series(current.id(), next), revision, null, null, false);
    }

    private boolean copyUnchangedBars(Series current, Preparation prep, StockChartCoverage.Range range, Instant now) {
        var cursor = copyCursor(prep.barCursor());
        var starts = jdbc.query("""
                SELECT starts_at_utc FROM stock_chart_bars
                WHERE series_id=? AND generation=? AND starts_at_utc>?
                    AND (starts_at_utc<? OR starts_at_utc>=?)
                ORDER BY starts_at_utc LIMIT 2001
                """, (rs, row) -> rs.getObject(1, LocalDateTime.class),
                current.id(), current.generation(), cursor, utc(range.from()), utc(range.through()));
        var last = starts.isEmpty() ? cursor : starts.get(Math.min(starts.size(), 2000) - 1);
        jdbc.update("""
                INSERT INTO stock_chart_bars
                SELECT series_id, ?, starts_at_utc, open_price, high_price, low_price, close_price,
                       volume, source_checked_at, confirmation_source
                FROM stock_chart_bars WHERE series_id=? AND generation=? AND starts_at_utc>? AND starts_at_utc<=?
                    AND (starts_at_utc<? OR starts_at_utc>=?)
                """, prep.series().generation(), current.id(), current.generation(), cursor, last,
                utc(range.from()), utc(range.through()));
        boolean done = starts.size() <= 2000;
        jdbc.update("""
                UPDATE stock_chart_generations SET bar_copy_cursor=?, bar_copy_done=?, progress_at=?
                WHERE series_id=? AND generation=?
                """, last, done, utc(now), current.id(), prep.series().generation());
        return done;
    }

    private boolean copyCorrectionCoverage(Series current, Preparation prep, Instant now) {
        var cursor = copyCursor(prep.coverageCursor());
        var starts = jdbc.query("""
                SELECT from_utc FROM stock_chart_coverage WHERE series_id=? AND generation=? AND from_utc>?
                ORDER BY from_utc LIMIT 2001
                """, (rs, row) -> rs.getObject(1, LocalDateTime.class),
                current.id(), current.generation(), cursor);
        var last = starts.isEmpty() ? cursor : starts.get(Math.min(starts.size(), 2000) - 1);
        jdbc.update("""
                INSERT INTO stock_chart_coverage
                SELECT series_id, ?, from_utc, through_exclusive_utc, kind, source_checked_at
                FROM stock_chart_coverage WHERE series_id=? AND generation=? AND from_utc>? AND from_utc<=?
                """, prep.series().generation(), current.id(), current.generation(), cursor, last);
        jdbc.update("""
                UPDATE stock_chart_generations SET coverage_copy_cursor=?, progress_at=? WHERE series_id=? AND generation=?
                """, last, utc(now), current.id(), prep.series().generation());
        return starts.size() <= 2000;
    }

    private static LocalDateTime copyCursor(LocalDateTime cursor) {
        return cursor == null ? LocalDateTime.of(1000, 1, 1, 0, 0) : cursor;
    }

    private boolean ownsLease(MaintenanceJob job, Instant now) {
        Integer matches = jdbc.queryForObject("""
                SELECT COUNT(*) FROM stock_chart_maintenance_jobs
                WHERE series_id=? AND job_kind='CORRECTION' AND lease_token=? AND lease_until>?
                """, Integer.class, job.id(), job.token(), utc(now));
        return matches != null && matches == 1;
    }

    private List<StockChartCoverage> without(List<StockChartCoverage> spans, StockChartCoverage.Range cut) {
        var result = new java.util.ArrayList<StockChartCoverage>();
        for (var span : spans) {
            if (!span.from().isBefore(cut.through()) || !cut.from().isBefore(span.through())) {
                result.add(span);
            } else {
                if (span.from().isBefore(cut.from())) {
                    result.add(new StockChartCoverage(span.from(), cut.from(), span.kind(), span.checkedAt()));
                }
                if (cut.through().isBefore(span.through())) {
                    result.add(new StockChartCoverage(cut.through(), span.through(), span.kind(), span.checkedAt()));
                }
            }
        }
        return List.copyOf(result);
    }

    public void expireSeconds(Instant cutoff) {
        if (!available()) {
            return;
        }
        var ids = jdbc.query("SELECT id, active_generation FROM stock_chart_series WHERE interval_code = 'SECOND'",
                (rs, row) -> new Series(rs.getLong(1), rs.getLong(2)));
        for (var series : ids) {
            write.executeWithoutResult(status -> {
                jdbc.update("""
                        DELETE FROM stock_chart_close_evidence WHERE series_id=? AND session_close_at<?
                        ORDER BY session_close_at LIMIT 2000
                        """, series.id(), utc(cutoff));
                jdbc.update("""
                        DELETE FROM stock_chart_bars
                        WHERE series_id = ? AND generation = ? AND starts_at_utc < ?
                        ORDER BY starts_at_utc LIMIT 2000
                        """, series.id(), series.generation(), utc(cutoff));
                jdbc.update("""
                        DELETE FROM stock_chart_coverage
                        WHERE series_id = ? AND generation = ? AND through_exclusive_utc <= ?
                        ORDER BY from_utc LIMIT 2000
                        """, series.id(), series.generation(), utc(cutoff));
                jdbc.update("""
                        UPDATE stock_chart_coverage SET from_utc = ?
                        WHERE series_id = ? AND generation = ? AND from_utc < ? AND through_exclusive_utc > ?
                        """, utc(cutoff), series.id(), series.generation(), utc(cutoff), utc(cutoff));
            });
        }
    }

    public void removeReplacedGenerations() {
        if (!available()) {
            return;
        }
        var replaced = jdbc.query("""
                SELECT series_id, generation FROM stock_chart_generations
                WHERE state = 'REPLACED' ORDER BY series_id, generation LIMIT 16
                """, (rs, row) -> new Series(rs.getLong(1), rs.getLong(2)));
        for (var series : replaced) {
            write.executeWithoutResult(status -> {
                jdbc.update("""
                        DELETE FROM stock_chart_bars WHERE series_id = ? AND generation = ?
                        ORDER BY starts_at_utc LIMIT 2000
                        """, series.id(), series.generation());
                jdbc.update("""
                        DELETE FROM stock_chart_coverage WHERE series_id = ? AND generation = ?
                        ORDER BY from_utc LIMIT 2000
                        """, series.id(), series.generation());
                jdbc.update("""
                        DELETE FROM stock_chart_generations AS gen
                        WHERE series_id = ? AND generation = ? AND state = 'REPLACED'
                          AND NOT EXISTS (SELECT 1 FROM stock_chart_bars AS bar
                              WHERE bar.series_id = gen.series_id AND bar.generation = gen.generation)
                          AND NOT EXISTS (SELECT 1 FROM stock_chart_coverage AS span
                              WHERE span.series_id = gen.series_id AND span.generation = gen.generation)
                        """, series.id(), series.generation());
            });
        }
    }

    private Object[] keyArgs(StockChartSeries key) {
        return new Object[]{key.sourceEnvironment(), key.market(), key.code(), key.interval().name(),
                key.adjustmentMode(), key.basisDateKey()};
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime timestamp) {
        return timestamp.toInstant(ZoneOffset.UTC);
    }

    private record Series(long id, long generation) {}

    public record Window(List<StockChartBar> rows, List<StockChartCoverage> coverage) {
        private static Window empty() {
            return new Window(List.of(), List.of());
        }
    }
}
