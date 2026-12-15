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
        String prefix = before == null ? "stock-detail-chart" : "stock-detail-history";
        String id = UUID.randomUUID().toString();
        var chunks = new ArrayList<List<Bar>>();
        var part = new ArrayList<Bar>();
        for (Bar bar : bars) {
            part.add(bar);
            if (part.size() > 32 || selections.size(sync, prefix + "-part",
                    partPayload(id, revision, 192, 192, part)) > MAX_CHUNK_BYTES) {
                part.remove(part.size() - 1);
                if (part.isEmpty()) {
                    return false;
                }
                chunks.add(List.copyOf(part));
                part.clear();
                part.add(bar);
                if (selections.size(sync, prefix + "-part",
                        partPayload(id, revision, 192, 192, part)) > MAX_CHUNK_BYTES) {
                    return false;
                }
            }
        }
        if (!part.isEmpty()) {
            chunks.add(List.copyOf(part));
        }
        for (int index = 0; index < chunks.size(); index++) {
            selections.send(sync, prefix + "-part", partPayload(id, revision, index, chunks.size(), chunks.get(index)));
        }
        var complete = new java.util.LinkedHashMap<String, Object>(Map.of("snapshotId", id, "chartRevision", revision,
                "partCount", chunks.size(), "barCount", bars.size(), "observedAt", checkedAt.toString()));
        if (before != null) {
            complete.put("before", before.toString());
        }
        if (next != null) {
            complete.put("nextBefore", next.toString());
        }
        selections.send(sync, prefix + "-complete", complete);
        return true;
    }

    void upsert(Sync sync, long from, long to, Bar bar, Instant checkedAt) {
        selections.send(sync, "stock-detail-chart-upsert", Map.of("fromRevision", from, "chartRevision", to,
                "bar", bar, "observedAt", checkedAt.toString()));
    }

    void patch(Sync sync, long from, long to, List<Bar> changed, String firstKey, Instant checkedAt) {
        selections.send(sync, "stock-detail-chart-patch", Map.of("fromRevision", from, "chartRevision", to,
                "bars", changed, "firstKey", firstKey, "observedAt", checkedAt.toString()));
    }

    private Map<String, Object> partPayload(String id, long revision, int index, int count, List<Bar> bars) {
        return Map.of("snapshotId", id, "chartRevision", revision, "partIndex", index, "partCount", count, "bars", bars);
    }
}
