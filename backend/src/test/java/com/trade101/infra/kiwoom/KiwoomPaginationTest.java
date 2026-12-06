package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.infra.kiwoom.error.KiwoomException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KiwoomPaginationTest extends KiwoomBusinessTestSupport {
    KiwoomPaginationTest() throws java.io.IOException {}

    @Test
    @DisplayName("명시적으로 요청한 후속 페이지도 최초 요청과 호출 한도를 공유한다")
    void post_sharesRateLimitWithFirstPage_explicitContinuation() {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0}", Map.of("cont-yn", "Y", "next-key", "cursor"));
        server.enqueue(200, "{\"return_code\":0}", Map.of("cont-yn", "N", "next-key", "unused"));

        // when
        var first = post();
        assertThat(first.nextKey()).contains("cursor");
        assertThat(server.requests()).hasSize(2);
        var next = post(credential, first.nextKey().orElseThrow());

        // then
        assertThat(next.nextKey()).isEmpty();
        var requests = server.requests();
        assertThat(requests).hasSize(3);
        assertThat(requests.get(1).headers().getFirst("cont-yn")).isNull();
        assertThat(requests.get(1).headers().getFirst("next-key")).isNull();
        assertThat(requests.get(2).headers().getFirst("cont-yn")).isEqualTo("Y");
        assertThat(requests.get(2).headers().getFirst("next-key")).isEqualTo("cursor");
        assertThat(requests.get(2).body()).isEqualTo(requests.get(1).body()).doesNotContain("cursor");
        assertThat(requests.get(2).receivedAtNanos() - requests.get(1).receivedAtNanos())
                .isEqualTo(Duration.ofSeconds(1).toNanos());
    }

    @Test
    void rejectsContinuationWithoutKey() {
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0}", Map.of("cont-yn", "Y"));

        assertThatThrownBy(this::post).isInstanceOf(KiwoomException.class);
        assertThat(server.requests()).hasSize(2);
    }
}
