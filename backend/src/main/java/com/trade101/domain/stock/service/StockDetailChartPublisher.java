package com.trade101.domain.stock.service;

import com.trade101.domain.stock.service.StockDetailSelectionService.Sync;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class StockDetailChartPublisher {
    private static final int MAX_CHUNK_BYTES = 12 * 1024;
    private final StockDetailSelectionService selections;

    StockDetailChartPublisher(StockDetailSelectionService selections) {
        this.selections = selections;
    }

    record Bar(LocalDate startDate, LocalDate endDate, BigDecimal open, BigDecimal high, BigDecimal low,
               BigDecimal close, long volume, String status, Instant time) {
        Bar(LocalDate startDate, LocalDate endDate, BigDecimal open, BigDecimal high, BigDecimal low,
                BigDecimal close, long volume, String status) {
            this(startDate, endDate, open, high, low, close, volume, status, null);
        }

        String key() {
            return time == null ? startDate.toString() : time.toString();
        }
    }

    boolean snapshot(Sync sync, List<Bar> bars, long revision, Instant checkedAt) {
        return snapshot(sync, bars, revision, checkedAt, null, null);
    }

    boolean snapshot(Sync sync, List<Bar> bars, long revision, Instant checkedAt, LocalDate before, LocalDate next) {
        return snapshot(sync, bars, revision, checkedAt, before, next, () -> true);
    }

    boolean snapshot(Sync sync, List<Bar> bars, long revision, Instant checkedAt, LocalDate before, LocalDate next,
            java.util.function.BooleanSupplier valid) {
        String prefix = before == null ? "stock-detail-chart" : "stock-detail-history";
        var metadata = new java.util.LinkedHashMap<String, Object>();
        if (before != null) {
            metadata.put("before", before.toString());
        }
        if (next != null) {
            metadata.put("nextBefore", next.toString());
        }
        return publishSnapshot(sync, prefix, bars, revision, checkedAt, metadata, Map.of(), valid);
    }

    boolean publishSnapshot(Sync sync, String prefix, List<Bar> bars, long revision, Instant checkedAt,
            Map<String, Object> metadata, Map<String, Object> partMetadata, java.util.function.BooleanSupplier valid) {
        return publishSnapshot(sync, prefix, bars, revision, checkedAt, metadata, partMetadata, valid, () -> {});
    }

    boolean publishSnapshot(Sync sync, String prefix, List<Bar> bars, long revision, Instant checkedAt,
            Map<String, Object> metadata, Map<String, Object> partMetadata, java.util.function.BooleanSupplier valid,
            Runnable beforeCompletionWrite) {
        String id = UUID.randomUUID().toString();
        var chunks = new ArrayList<List<Bar>>();
        // 보통 32봉 전체가 들어간다. 바이트 한도를 넘을 때만 들어갈 수 있는 가장 긴 접두 구간을 찾는다.
        for (int start = 0; start < bars.size();) {
            int low = start;
            int high = Math.min(start + 32, bars.size());
            int end = high;
            while (low < high) {
                int bytes = selections.size(sync, prefix + "-part",
                        partPayload(id, revision, 192, 192, bars.subList(start, end), partMetadata));
                if (bytes <= MAX_CHUNK_BYTES) {
                    low = end;
                } else {
                    high = end - 1;
                }
                end = (low + high + 1) / 2;
            }
            if (low == start) {
                return false;
            }
            chunks.add(List.copyOf(bars.subList(start, low)));
            start = low;
        }
        var parts = new ArrayList<Map<String, Object>>(chunks.size());
        for (int index = 0; index < chunks.size(); index++) {
            parts.add(partPayload(id, revision, index, chunks.size(), chunks.get(index), partMetadata));
        }
        var complete = new java.util.LinkedHashMap<String, Object>(Map.of("snapshotId", id, "chartRevision", revision,
                "partCount", chunks.size(), "barCount", bars.size(), "observedAt", checkedAt.toString()));
        complete.putAll(metadata);
        if ("stock-detail-history".equals(prefix)) {
            selections.sendHistory(sync, parts, complete, valid);
            return true;
        }
        for (var part : parts) {
            selections.send(sync, prefix + "-part", part, valid);
        }
        selections.send(sync, prefix + "-complete", complete, () -> {
            if (!valid.getAsBoolean()) {
                return false;
            }
            beforeCompletionWrite.run();
            return true;
        });
        return true;
    }

    void upsert(Sync sync, long from, long to, Bar bar, Instant checkedAt, java.util.function.BooleanSupplier valid) {
        selections.send(sync, "stock-detail-chart-upsert", Map.of("fromRevision", from, "chartRevision", to,
                "bar", bar, "observedAt", checkedAt.toString()), valid);
    }

    void patch(Sync sync, long from, long to, List<Bar> changed, String firstKey, Instant checkedAt,
            java.util.function.BooleanSupplier valid) {
        selections.send(sync, "stock-detail-chart-patch", Map.of("fromRevision", from, "chartRevision", to,
                "bars", changed, "firstKey", firstKey, "observedAt", checkedAt.toString()), valid);
    }

    private Map<String, Object> partPayload(String id, long revision, int index, int count, List<Bar> bars,
            Map<String, Object> metadata) {
        var payload = new java.util.LinkedHashMap<String, Object>(Map.of("snapshotId", id, "chartRevision", revision,
                "partIndex", index, "partCount", count, "bars", bars));
        payload.putAll(metadata);
        return payload;
    }
}
