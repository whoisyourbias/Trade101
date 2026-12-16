package com.trade101.domain.stock.service;

import com.trade101.domain.stock.entity.StockChartCoverage.Range;
import com.trade101.domain.stock.service.StockChartHistoryService.HistoryCursor;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class StockChartGaps {
    private static final int MAX_OPEN = 192;
    private static final int MAX_REPLAY = 64;
    private static final long REPLAY_SECONDS = 120;
    private final Map<String, Gap> open = new LinkedHashMap<>();
    private final Map<String, Gap> replay = new LinkedHashMap<>();

    synchronized String add(Range range) {
        if (open.size() >= MAX_OPEN || open.values().stream().anyMatch(gap -> gap.range.equals(range))
                || replay.values().stream().anyMatch(gap -> gap.range.equals(range))) {
            return null;
        }
        String id = UUID.randomUUID().toString();
        open.put(id, new Gap(range));
        return id;
    }

    synchronized Range range(String id) {
        var gap = get(id);
        return gap == null ? null : gap.range;
    }

    synchronized boolean accepts(String id, Instant before) {
        var gap = get(id);
        return gap != null && (before == null || gap.cursors.contains(before));
    }

    synchronized void issue(String id, Instant before) {
        var gap = get(id);
        if (gap != null) {
            gap.cursors.add(before);
        }
    }

    synchronized boolean exhausted(String id) {
        var gap = get(id);
        return gap != null && gap.exhausted;
    }

    synchronized void markExhausted(String id) {
        var gap = get(id);
        if (gap != null) {
            gap.exhausted = true;
        }
    }

    synchronized HistoryCursor position(String id, Instant before) {
        var gap = get(id);
        return gap == null ? null : gap.positions.get(before);
    }

    synchronized void position(String id, Instant before, HistoryCursor position) {
        var gap = get(id);
        if (gap != null) {
            if (position == null) {
                gap.positions.remove(before);
            } else {
                gap.positions.put(before, position);
            }
        }
    }

    synchronized void complete(String id, Instant now) {
        var gap = open.remove(id);
        if (gap != null) {
            retain(id, gap, now);
        }
    }

    synchronized void prune(Instant cutoff, Instant now) {
        replay.values().removeIf(gap -> !gap.replayUntil.isAfter(now));
        var iterator = open.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!entry.getValue().range.through().isAfter(cutoff)) {
                retain(entry.getKey(), entry.getValue(), now);
                iterator.remove();
            }
        }
    }

    private Gap get(String id) {
        var gap = open.get(id);
        return gap == null ? replay.get(id) : gap;
    }

    private void retain(String id, Gap gap, Instant now) {
        gap.positions.clear();
        gap.replayUntil = now.plusSeconds(REPLAY_SECONDS);
        replay.put(id, gap);
        if (replay.size() > MAX_REPLAY) {
            replay.remove(replay.keySet().iterator().next());
        }
    }

    private static final class Gap {
        private final Range range;
        private final HashSet<Instant> cursors = new HashSet<>();
        private final Map<Instant, HistoryCursor> positions = new HashMap<>();
        private boolean exhausted;
        private Instant replayUntil;

        private Gap(Range range) {
            this.range = range;
        }
    }
}
