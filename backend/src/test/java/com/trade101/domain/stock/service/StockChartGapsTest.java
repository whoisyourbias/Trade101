package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.stock.entity.StockChartCoverage.Range;
import com.trade101.domain.stock.gateway.StockChartGateway.TickPosition;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StockChartGapsTest {
    @Test
    @DisplayName("192개를 넘게 완료해도 새 간극을 열고 최근 완료 커서를 재전송할 수 있다")
    void add_keepsAvailableSlots_afterSequentialCompletions() {
        // given
        var gaps = new StockChartGaps();
        var now = Instant.parse("2026-12-15T00:00:00Z");
        String firstId = null;
        String latestId = null;
        Instant latestCursor = null;

        // when
        for (int i = 0; i < 200; i++) {
            var from = now.plusSeconds(i * 5L);
            var id = gaps.add(new Range(from, from.plusSeconds(4)));
            var cursor = from.plusSeconds(2);
            assertThat(id).isNotNull();
            gaps.issue(id, cursor);
            gaps.position(id, cursor, new StockChartHistoryService.HistoryCursor(1, new TickPosition("next", null, null, Set.of())));
            gaps.complete(id, now);
            if (firstId == null) {
                firstId = id;
            }
            latestId = id;
            latestCursor = cursor;
        }

        // then
        assertThat(gaps.range(firstId)).isNull();
        assertThat(gaps.accepts(latestId, latestCursor)).isTrue();
        assertThat(gaps.position(latestId, latestCursor)).isNull();
        assertThat(gaps.add(new Range(now.plusSeconds(1000), now.plusSeconds(1004)))).isNotNull();
    }

    @Test
    @DisplayName("만료된 진행 간극의 최근 커서를 잠시 재전송한 뒤 제거한다")
    void prune_keepsShortReplay_afterRetentionExpires() {
        // given
        var gaps = new StockChartGaps();
        var open = Instant.parse("2026-12-15T00:00:00Z");
        var cursor = open.minusSeconds(3);
        var id = gaps.add(new Range(open.minusSeconds(5), open));
        gaps.issue(id, cursor);

        // when & then
        gaps.prune(open, open);
        assertThat(gaps.accepts(id, cursor)).isTrue();
        gaps.prune(open, open.plusSeconds(121));
        assertThat(gaps.accepts(id, cursor)).isFalse();
    }
}
