package com.trade101.global.sse;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.global.observability.StockChartTrace;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class StockDetailHistoryFixtures implements StockChartGateway {
    public static final List<String> CODES = StockDetailHistoryFeed.CODES;
    public static final List<LocalDate> SESSIONS = StockDetailHistoryFeed.SESSIONS;
    public static final ZoneId KST = StockDetailHistoryFeed.KST;
    public static final Instant NOW = StockDetailHistoryFeed.NOW;
    public static final LocalDateTime FROM = SESSIONS.get(0).atTime(9, 0);
    public static final LocalDateTime THROUGH = LocalDateTime.ofInstant(NOW, KST);
    public static final LocalDateTime GAP_FROM = SESSIONS.get(4).atTime(9, 58, 40);
    public static final LocalDateTime GAP_THROUGH = GAP_FROM.plusSeconds(20);

    public record Call(String code, Interval interval, LocalDateTime from, LocalDateTime through, String traceId) {}

    private final StockDetailHistoryFeed feed = new StockDetailHistoryFeed();
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final AtomicInteger remainingFailures = new AtomicInteger();
    private volatile PausedGap pausedGap;
    private volatile LocalDateTime emptyBefore;

    void exhaustBefore(LocalDateTime before) {
        emptyBefore = before;
    }

    record PausedGap(CompletableFuture<Void> entered, CompletableFuture<Void> release) {}

    PausedGap pauseGap() {
        var gap = new PausedGap(new CompletableFuture<>(), new CompletableFuture<>());
        pausedGap = gap;
        return gap;
    }

    public List<Row> seconds(String code) {
        return feed.seconds(code);
    }

    public List<Call> calls() {
        return List.copyOf(calls);
    }

    public void failNextGap() {
        remainingFailures.incrementAndGet();
    }

    @Override
    public TickPage tickPage(long memberId, String code, LocalDateTime from, LocalDateTime before,
            Optional<TickPosition> position, BooleanSupplier current) {
        calls.add(new Call(code, Interval.SECOND, from, before, StockChartTrace.current()));
        return tickResponse(code, from, before);
    }

    private TickPage tickResponse(String code, LocalDateTime from, LocalDateTime before) {
        if (before.equals(emptyBefore)) {
            return new TickPage(List.of(), null, null, Optional.empty(), true);
        }
        var pause = pausedGap;
        if (from.equals(GAP_FROM) && pause != null) {
            pausedGap = null;
            pause.entered().complete(null);
            pause.release().orTimeout(5, java.util.concurrent.TimeUnit.SECONDS).join();
        }
        if (from.equals(GAP_FROM) && remainingFailures.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
            throw new IllegalStateException("Fixture gap is temporarily unavailable");
        }
        var rows = seconds(code).stream()
                .filter(row -> !row.time().isBefore(from) && row.time().isBefore(before))
                .sorted(Comparator.comparing(Row::time).reversed()).toList();
        var floor = from.isBefore(FROM) ? FROM : from;
        var through = before.isAfter(THROUGH) ? THROUGH : before;
        return new TickPage(rows, floor.isBefore(through) ? floor : null, floor.isBefore(through) ? through : null,
                Optional.empty(), from.isBefore(FROM));
    }

    private volatile IntradaySnapshot suppliedSnapshot;

    void supplyIntradaySnapshot(List<Row> rows) {
        suppliedSnapshot = new IntradaySnapshot(List.copyOf(rows), true);
    }

    @Override
    public IntradaySnapshot intradaySnapshot(long memberId, String code, Interval interval, LocalDate from, LocalDate through,
            BooleanSupplier current) {
        var supplied = suppliedSnapshot;
        if (supplied == null) {
            return StockChartGateway.super.intradaySnapshot(memberId, code, interval, from, through, current);
        }
        calls.add(new Call(code, interval, from.atStartOfDay(), through.plusDays(1).atStartOfDay(), StockChartTrace.current()));
        return supplied;
    }

    @Override
    public List<Row> load(long memberId, String code, Interval interval, LocalDate from, LocalDate through,
            BooleanSupplier current) {
        calls.add(new Call(code, interval, from.atStartOfDay(), through.plusDays(1).atStartOfDay(), StockChartTrace.current()));
        return feed.intraday(code, interval, from, through);
    }

    @Override
    public AdjustedPage adjustedPage(long memberId, String code, Interval interval, LocalDate basis,
            LocalDate from, LocalDate through, AdjustedPosition position, BooleanSupplier current) {
        calls.add(new Call(code, interval, from.atStartOfDay(), through.plusDays(1).atStartOfDay(), StockChartTrace.current()));
        return new AdjustedPage(feed.dated(code, from, through), Optional.empty(), from, true);
    }
}
