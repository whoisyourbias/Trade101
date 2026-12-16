package com.trade101.domain.stock.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.entity.StockChartBar;
import com.trade101.domain.stock.entity.StockChartCoverage;
import com.trade101.domain.stock.entity.StockChartSeries;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

class StockChartHistoryRepositoryTest {
    @Test
    @DisplayName("연속 조회에 요청한 페이지의 검증 구간만 포함한다")
    void pageWindow_returnsCoverageForPage_whenOlderIntervalsExist() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            Flyway.configure().dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()).load().migrate();
            try (var source = new SingleConnectionDataSource(mysql.getJdbcUrl(), mysql.getUsername(),
                    mysql.getPassword(), true)) {
                var jdbc = new JdbcTemplate(source);
                var beans = new DefaultListableBeanFactory();
                beans.registerSingleton("jdbcTemplate", jdbc);
                var repository = new StockChartHistoryRepository(beans.getBeanProvider(JdbcTemplate.class));
                var key = StockChartSeries.domestic("mock", "005930", Interval.SECOND, null);
                var start = Instant.parse("2026-12-14T00:00:00Z");
                var through = start.plusSeconds(8192);
                var bars = java.util.stream.IntStream.range(0, 2048)
                        .mapToObj(i -> bar(start.plusSeconds(i * 4L + 1), 100, through)).toList();
                repository.save(key, bars, null);
                jdbc.update("""
                        INSERT INTO stock_chart_coverage
                            (series_id, generation, from_utc, through_exclusive_utc, kind, source_checked_at)
                        WITH RECURSIVE digit(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM digit WHERE n<63)
                        SELECT s.id, s.active_generation, TIMESTAMPADD(SECOND, 2*(64*a.n+b.n), '2026-12-14'),
                               TIMESTAMPADD(SECOND, 2*(64*a.n+b.n+1), '2026-12-14'),
                               IF(MOD(b.n,2)=0,'COMPLETE','NO_TRADE'), '2026-12-14 03:00:00'
                        FROM stock_chart_series s CROSS JOIN digit a CROSS JOIN digit b
                        """);

                // when
                var page = repository.pageWindow(key, start, through, 193).window();
                var oldest = page.rows().get(192).start();
                var tail = repository.pageWindow(key, start, start.plusSeconds(80), 193).window();

                // then
                assertThat(page.coverage()).hasSize(386);
                assertThat(page.coverage().get(0).from()).isEqualTo(oldest.minusSeconds(1));
                assertThat(StockChartCoverage.missing(oldest, through, page.coverage())).isEmpty();
                assertThat(tail.coverage()).hasSize(40);
                assertThat(repository.window(key, start, through, 193).coverage()).hasSize(4096);
            }
        }
    }

    @Test
    @DisplayName("한 페이지보다 많은 봉을 저장하고 오래된 응답으로 확정 값을 덮어쓰지 않는다")
    void save_preservesNewerRows_whenRepeatedPageContainsOlderValues() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            Flyway.configure().dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()).load().migrate();
            try (var source = new SingleConnectionDataSource(mysql.getJdbcUrl(), mysql.getUsername(),
                    mysql.getPassword(), true)) {
                var jdbc = new JdbcTemplate(source);
                var beans = new DefaultListableBeanFactory();
                beans.registerSingleton("jdbcTemplate", jdbc);
                var repository = new StockChartHistoryRepository(beans.getBeanProvider(JdbcTemplate.class));
                var key = StockChartSeries.domestic("mock", "005930", Interval.SECOND, null);
                var start = Instant.parse("2026-12-14T01:30:00Z");
                var checked = start.plusSeconds(400);
                var bars = java.util.stream.IntStream.range(0, 385)
                        .mapToObj(i -> bar(start.plusSeconds(i), 100 + i, checked)).toList();
                repository.save(key, List.of(bars.get(0)), null);

                // when
                repository.save(key, bars, null);
                repository.save(key, bars.stream().map(row -> bar(row.start(), 10, checked.minusSeconds(1))).toList(), null);

                // then
                assertThat(repository.window(key, start, checked, 386).rows()).containsExactlyInAnyOrderElementsOf(bars);
            }
        }
    }

    @Test
    @DisplayName("확정 초봉과 조회 범위를 재시작 후 재사용하고 오래된 응답으로 덮어쓰지 않는다")
    void window_keepsConfirmedRows_afterRepositoryRestart() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("jdbcTemplate", new JdbcTemplate(dataSource));
            var provider = beans.getBeanProvider(JdbcTemplate.class);
            var first = new StockChartHistoryRepository(provider);
            var key = StockChartSeries.domestic("mock", "005930", Interval.SECOND, null);
            Instant start = Instant.parse("2026-12-14T01:30:00Z");
            Instant checked = start.plusSeconds(4);
            first.save(key, List.of(bar(start, 100, checked)),
                    new StockChartCoverage(start, start.plusSeconds(1), StockChartCoverage.Kind.COMPLETE, checked));

            // when
            var second = new StockChartHistoryRepository(provider);
            second.save(key, List.of(bar(start, 90, checked.minusSeconds(1))), null);
            var window = second.window(StockChartSeries.domestic("mock", "005930", Interval.SECOND, null),
                    start, start.plusSeconds(1), 193);

            // then
            assertThat(window.rows()).containsExactly(bar(start, 100, checked));
            assertThat(StockChartCoverage.missing(start, start.plusSeconds(1), window.coverage())).isEmpty();
        }
    }

    @Test
    @DisplayName("이력 재전달 범위와 쓰기 판을 같은 읽기 스냅샷에서 가져온다")
    void versionedWindow_keepsMatchingRowsAndRevision_whenWriterCommitsDuringRead() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var readSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var writeSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(readSource).load().migrate();
            var writers = new DefaultListableBeanFactory();
            writers.registerSingleton("jdbcTemplate", new JdbcTemplate(writeSource));
            var writer = new StockChartHistoryRepository(writers.getBeanProvider(JdbcTemplate.class));
            var beforeReturn = new AtomicReference<Runnable>();
            var readers = new DefaultListableBeanFactory();
            readers.registerSingleton("jdbcTemplate", new JdbcTemplate(readSource) {
                @Override
                public <T> T query(String sql, ResultSetExtractor<T> extractor, Object... args) {
                    var result = super.query(sql, extractor, args);
                    if (sql.startsWith("SELECT s.active_generation, s.write_revision")) {
                        var writerCommit = beforeReturn.getAndSet(null);
                        if (writerCommit != null) {
                            writerCommit.run();
                        }
                    }
                    return result;
                }
            });
            var reader = new StockChartHistoryRepository(readers.getBeanProvider(JdbcTemplate.class));
            var key = StockChartSeries.domestic("mock", "005930", Interval.SECOND, null);
            var from = Instant.parse("2026-12-14T01:30:00Z");
            var through = from.plusSeconds(1);
            var original = bar(from, 100, from.plusSeconds(4));
            var amended = bar(from, 101, from.plusSeconds(5));
            writer.save(key, List.of(original), null);
            var revision = writer.version(key);
            beforeReturn.set(() -> writer.save(key, List.of(amended, bar(through, 120, from.plusSeconds(5))), null));

            // when
            var during = reader.versionedWindow(key, from, through, 193);
            var after = reader.versionedWindow(key, from, through, 193);

            // then
            assertThat(beforeReturn.get()).isNull();
            assertThat(during.version()).isEqualTo(revision);
            assertThat(during.window().rows()).containsExactly(original);
            assertThat(after.version().writeRevision()).isEqualTo(revision.writeRevision() + 1);
            assertThat(after.window().rows()).containsExactly(amended);
        }
    }

    @Test
    @DisplayName("정정 대기 범위를 가리고 검증한 새 판만 공개한다")
    void window_hidesAffectedBars_untilCorrectionGenerationIsPublished() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            var jdbc = new JdbcTemplate(dataSource);
            beans.registerSingleton("jdbcTemplate", jdbc);
            var repository = new StockChartHistoryRepository(beans.getBeanProvider(JdbcTemplate.class));
            Instant start = Instant.parse("2026-12-14T15:00:00Z");
            Instant checked = start.plusSeconds(60);
            var key = StockChartSeries.domestic("mock", "005930", Interval.DAY, java.time.LocalDate.parse("2026-12-15"));
            var range = new StockChartCoverage.Range(start, start.plusSeconds(86400));
            repository.save(key, List.of(bar(start, 100, checked)),
                    new StockChartCoverage(range.from(), range.through(), StockChartCoverage.Kind.COMPLETE, checked));
            var unchanged = java.util.stream.IntStream.rangeClosed(1, 2001)
                    .mapToObj(index -> bar(range.through().plusSeconds(index * 86400L), 105, checked)).toList();
            repository.save(key, unchanged, null);
            var job = repository.claimMaintenance("mock", checked);

            // when
            assertThat(job).isNotNull();
            repository.markCorrection(job, range, checked.plusSeconds(1));
            var hidden = repository.window(key, range.from(), range.through(), 193);
            var oldRevision = repository.version(key);
            assertThat(oldRevision.correction()).isEqualTo(range);
            assertThat(oldRevision.correctionFailed()).isFalse();
            jdbc.update("UPDATE stock_chart_maintenance_jobs SET last_failure_at = UTC_TIMESTAMP(6) WHERE job_kind='CORRECTION'");
            var failed = repository.version(key);
            assertThat(failed.correctionFailed()).isTrue();
            assertThat(failed).isEqualTo(repository.versionedWindow(key, range.from(), range.through(), 193).version());
            jdbc.update("UPDATE stock_chart_maintenance_jobs SET last_failure_at = NULL WHERE job_kind='CORRECTION'");
            var extra = bar(range.through(), 120, checked.plusSeconds(2));
            repository.save(key, List.of(extra), null);
            assertThat(repository.replaceCorrection(job, List.of(bar(start, 80, checked.plusSeconds(2))), range,
                    checked.plusSeconds(2), oldRevision)).isFalse();
            var currentRevision = repository.version(key);
            var replacement = List.of(bar(start, 80, checked.plusSeconds(2)));
            assertThat(repository.replaceCorrection(job, replacement, range, checked.plusSeconds(2), currentRevision))
                    .isFalse();
            assertThat(repository.version(key).generation()).isEqualTo(1);
            var restarted = new StockChartHistoryRepository(beans.getBeanProvider(JdbcTemplate.class));
            assertThat(restarted.replaceCorrection(job, replacement, range, checked.plusSeconds(3), currentRevision))
                    .isTrue();
            assertThat(repository.window(key, range.through(), range.through().plusSeconds(1), 193).rows()).containsExactly(extra);

            // then
            assertThat(hidden.rows()).isEmpty();
            assertThat(hidden.coverage()).isEmpty();
            assertThat(repository.version(key).generation()).isEqualTo(2);
            assertThat(repository.window(key, range.from(), range.through(), 193).rows())
                    .containsExactly(bar(start, 80, checked.plusSeconds(2)));

            repository.removeReplacedGenerations();
            repository.removeReplacedGenerations();
            assertThat(jdbc.queryForList("SHOW INDEX FROM stock_chart_generations"))
                    .extracting(index -> index.get("Key_name")).contains("ix_stock_chart_generation_state");
            assertThat(jdbc.queryForList("SHOW INDEX FROM stock_chart_maintenance_jobs"))
                    .extracting(index -> index.get("Key_name")).contains("ix_stock_chart_maintenance_due");
            assertThat(jdbc.queryForList("SELECT generation FROM stock_chart_generations", Long.class)).containsExactly(2L);
            assertThat(repository.window(key, range.from(), range.through(), 193).rows())
                    .containsExactly(bar(start, 80, checked.plusSeconds(2)));
        }
    }

    @Test
    @DisplayName("확인 종류를 분리하고 확인 범위 쓰기가 실패하면 봉도 롤백한다")
    void save_keepsCoverageKindsAndRollsBackBar_whenCoverageWriteFails() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var dataSource = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(dataSource).load().migrate();
            var beans = new DefaultListableBeanFactory();
            var jdbc = new JdbcTemplate(dataSource);
            beans.registerSingleton("jdbcTemplate", jdbc);
            var repository = new StockChartHistoryRepository(beans.getBeanProvider(JdbcTemplate.class));
            var key = StockChartSeries.domestic("mock", "005930", Interval.SECOND, null);
            Instant start = Instant.parse("2026-12-15T00:00:00Z");
            Instant checked = start.plusSeconds(10);
            var empty = new StockChartCoverage(start, start.plusSeconds(3), StockChartCoverage.Kind.NO_TRADE, checked);
            var filled = new StockChartCoverage(start.plusSeconds(1), start.plusSeconds(2),
                    StockChartCoverage.Kind.COMPLETE, checked.plusSeconds(1));

            // when
            repository.save(key, List.of(), empty);
            repository.save(key, List.of(bar(filled.from(), 100, filled.checkedAt())), filled);
            repository.save(key, List.of(), empty);
            var window = repository.window(key, start, start.plusSeconds(4), 193);

            // then
            assertThat(window.coverage()).extracting(StockChartCoverage::kind)
                    .containsExactly(StockChartCoverage.Kind.NO_TRADE, StockChartCoverage.Kind.COMPLETE, StockChartCoverage.Kind.NO_TRADE);
            var rolledBackSeries = StockChartSeries.domestic("mock", "000660", Interval.SECOND, null);
            jdbc.update("ALTER TABLE stock_chart_coverage ADD CHECK (from_utc <> '2026-12-15 00:00:05')");
            var rejected = new StockChartCoverage(start.plusSeconds(5), start.plusSeconds(6),
                    StockChartCoverage.Kind.COMPLETE, checked);
            assertThatThrownBy(() -> repository.save(rolledBackSeries, List.of(bar(start.plusSeconds(4), 99, checked)), rejected))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(repository.window(rolledBackSeries, start, start.plusSeconds(8), 193).rows()).isEmpty();
            assertThat(repository.version(rolledBackSeries).generation()).isZero();

            var cutoff = start.plusSeconds(2);
            repository.expireSeconds(cutoff);
            repository.save(key, List.of(bar(start.plusSeconds(1), 100, checked.plusSeconds(2))), filled,
                    repository.version(key).generation(), () -> cutoff);
            var afterOpening = repository.window(key, start, start.plusSeconds(4), 193);
            assertThat(afterOpening.rows()).isEmpty();
            assertThat(afterOpening.coverage()).singleElement().satisfies(remaining -> {
                assertThat(remaining.from()).isEqualTo(cutoff);
                assertThat(remaining.through()).isEqualTo(start.plusSeconds(3));
            });
        }
    }

    private StockChartBar bar(Instant start, long price, Instant checkedAt) {
        var value = BigDecimal.valueOf(price);
        return new StockChartBar(start, value, value, value, value, 5, checkedAt);
    }
}
