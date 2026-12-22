package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

class OrderTutorialContentTest {
    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"0, SELL, 10000", "1, BUY, 9950"})
    @DisplayName("즉시 매수는 가장 낮은 매도호가, 즉시 매도는 가장 높은 매수호가를 짚는다")
    void load_selectsBestOppositeQuote_immediateOrder(int index, String side, int price) throws IOException {
        // given
        var step = CurriculumCatalog.lesson("2-1", directory).steps().get(index);
        var quotes = step.material().data().rows().stream()
                .filter(row -> row.path("side").asString().equals(side) && row.path("quantity").asInt() > 0)
                .toList();

        // when
        Comparator<JsonNode> byPrice = Comparator.comparingInt(row -> row.path("price").asInt());
        var best = quotes.stream().min(side.equals("SELL") ? byPrice : byPrice.reversed()).orElseThrow();

        // then
        assertThat(best.path("price").asInt()).isEqualTo(price);
        assertThat(quotes).filteredOn(row -> row.path("price").asInt() == price).hasSize(1);
        CurriculumAssertions.assertTarget(step, best, "price");
    }

    @Test
    @DisplayName("일부 체결 뒤에는 09시 11분의 미체결 수량을 짚는다")
    void load_selectsLatestRemainingQuantity_partialFill() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("2-2", directory);
        var step = lesson.steps().get(1);
        var rows = step.material().data().rows();

        // when
        var current = rows.get(1);
        int remaining = current.path("ordered").asInt() - current.path("filled").asInt();

        // then
        assertThat(rows).isEqualTo(lesson.steps().get(0).material().data().rows());
        assertThat(rows).extracting(row -> row.path("time").asString()).containsExactly("09:10", "09:11");
        assertThat(rows).extracting(row -> row.path("ordered").asInt()).containsExactly(10, 10);
        assertThat(rows).extracting(row -> row.path("filled").asInt()).containsExactly(0, 4);
        assertThat(rows).extracting(row -> row.path("remaining").asInt()).containsExactly(10, remaining);
        assertThat(remaining).isEqualTo(6);
        CurriculumAssertions.assertTarget(step, current, "remaining");
    }

    @Test
    @DisplayName("취소 확인 직전 2주가 더 체결되면 갱신된 미체결 4주만 취소한다")
    void load_cancelsLatestRemainder_additionalFill() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("2-3", directory).steps().get(1);
        var rows = step.material().data().rows();

        // when
        int additional = rows.get(1).path("filled").asInt() - rows.get(0).path("filled").asInt();
        int remaining = rows.get(0).path("remaining").asInt() - additional;

        // then
        assertThat(rows).extracting(row -> row.path("time").asString()).containsExactly("10:00", "10:01");
        assertThat(rows).extracting(row -> row.path("ordered").asInt()).containsExactly(10, 10);
        assertThat(rows).extracting(row -> row.path("filled").asInt()).containsExactly(4, 6);
        assertThat(rows).extracting(row -> row.path("remaining").asInt()).containsExactly(6, remaining);
        assertThat(remaining).isEqualTo(4);
        CurriculumAssertions.assertChoice(step, "four", "최신 잔량", remaining + "주", "전부 취소");
    }

    @Test
    @DisplayName("11,000원에 매도하려는 주문에서 10,100원으로 잘못 입력한 지정가 칸을 짚는다")
    void load_selectsMistypedLimitPrice_sellConfirmation() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("2-5", directory).steps().get(0);

        // when
        var confirmation = step.material().data().rows().get(0);

        // then
        assertThat(step.instruction()).contains("10주", "11,000원", "지정가 매도");
        assertThat(confirmation.path("side").asString()).isEqualTo("SELL");
        assertThat(confirmation.path("orderType").asString()).isEqualTo("LIMIT");
        assertThat(confirmation.path("quantity").asInt()).isEqualTo(10);
        assertThat(confirmation.path("limitPrice").asInt()).isEqualTo(10100);
        assertThat(step.expectedAnswer().targetId()).isEqualTo("sell-price");
        CurriculumAssertions.assertTarget(step, confirmation, "limitPrice");
    }

    @Test
    @DisplayName("주문 수업의 공개 자료와 개념별 퀴즈를 검증한다")
    void load_matchesContract_orderLessons() throws IOException {
        // given
        var t201 = CurriculumCatalog.lesson("2-1", directory);
        var t202 = CurriculumCatalog.lesson("2-2", directory);
        var t203 = CurriculumCatalog.lesson("2-3", directory);
        var t204 = CurriculumCatalog.lesson("2-4", directory);
        var t205 = CurriculumCatalog.lesson("2-5", directory);

        // when
        CurriculumAssertions.check(t201);
        CurriculumAssertions.check(t202);
        CurriculumAssertions.check(t203);
        CurriculumAssertions.check(t204);
        CurriculumAssertions.check(t205);

        // then
        assertThat(t204.steps().get(5).expectedAnswer().field()).isEqualTo("availableQuantity");
        assertThat(t205.steps()).extracting(step -> step.answerSpec().type().name())
                .containsExactly("SELECT", "CHOICE", "NUMBER");
        assertThat(t205.steps().get(1).expectedAnswer().choiceId()).isEqualTo("prior-bid");
        assertThat(t205.steps().get(2).expectedAnswer().value()).isZero();
    }
}
