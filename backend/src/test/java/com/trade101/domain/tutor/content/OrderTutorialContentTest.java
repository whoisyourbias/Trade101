package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

class OrderTutorialContentTest {
    @TempDir
    Path directory;

    @Test
    @DisplayName("즉시 매수는 가장 낮은 매도호가를 고르고 시장가 매도는 높은 매수호가부터 잔량을 소진한다")
    void load_usesOppositeQuotes_marketOrders() throws IOException {
        // given
        var steps = CurriculumCatalog.lesson("2-1", directory).steps();
        var buy = steps.get(0);
        var sell = steps.get(1);
        Comparator<JsonNode> byPrice = Comparator.comparingInt(row -> row.path("price").asInt());

        // when
        var ask = buy.material().data().rows().stream()
                .filter(row -> row.path("side").asString().equals("SELL") && row.path("quantity").asInt() > 0)
                .min(byPrice).orElseThrow();
        int askPrice = ask.path("price").asInt();
        var bids = sell.material().data().rows().stream()
                .filter(row -> row.path("side").asString().equals("BUY") && row.path("quantity").asInt() > 0)
                .sorted(byPrice.reversed()).toList();

        // then
        assertThat(askPrice).isEqualTo(10050);
        CurriculumAssertions.assertChoice(buy, "c", String.format(Locale.KOREA, "%,d원", askPrice),
                "팔려는 주문 중 가장 낮은 가격");
        assertThat(sell.instruction()).contains("7주", "시장가");
        assertThat(bids).extracting(row -> row.path("price").asInt()).containsExactly(9960, 9920);
        assertThat(bids.get(0).path("quantity").asInt()).isEqualTo(5);
        assertThat(bids.get(1).path("quantity").asInt()).isGreaterThanOrEqualTo(2);
        CurriculumAssertions.assertChoice(sell, "b", "9,960원에 5주", "9,920원에 2주", "높은 매수호가");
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
        var first = lesson.steps().get(0);
        assertThat(first.material().data().rows()).extracting(row -> row.path("filled").asInt()).containsExactly(0, 4);
        CurriculumAssertions.assertChoice(first, "d", "4주 늘었어요");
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
    @DisplayName("11,000원 이상을 원해도 입력한 매도 지정가가 10,100원이면 10,600원에 체결될 수 있다")
    void load_checksMistypedLimitPrice_sellConfirmation() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("2-5", directory).steps().get(0);

        // when
        var confirmation = step.material().data().rows().get(0);

        // then
        assertThat(step.instruction()).contains("10주", "11,000원", "지정가 주문");
        assertThat(confirmation.path("side").asString()).isEqualTo("SELL");
        assertThat(confirmation.path("orderType").asString()).isEqualTo("LIMIT");
        assertThat(confirmation.path("quantity").asInt()).isEqualTo(10);
        assertThat(confirmation.path("limitPrice").asInt()).isEqualTo(10100);
        int possiblePrice = 10600;
        assertThat(possiblePrice).isGreaterThanOrEqualTo(confirmation.path("limitPrice").asInt()).isLessThan(11000);
        CurriculumAssertions.assertChoice(step, "c", String.format(Locale.KOREA, "%,d원", possiblePrice), "가격 조건");
    }

    @Test
    @DisplayName("선행 매수호가의 잔량만큼 부분 체결되고 별도 주문에서 대기 수량 중 일부만 취소한다")
    void load_matchesFillAndCancellation_priorBid() throws IOException {
        // given
        var steps = CurriculumCatalog.lesson("2-5", directory).steps();
        var sell = steps.get(0).material().data().rows().get(0);
        var bid = steps.get(1).material().data().rows().get(0);
        var history = steps.get(2).material().data().rows().get(0);

        // when
        int bidPrice = bid.path("price").asInt();
        int bidQuantity = bid.path("quantity").asInt();
        int sellQuantity = sell.path("quantity").asInt();
        int remaining = history.path("ordered").asInt() - history.path("filled").asInt();

        // then
        assertThat(steps.get(1).instruction()).contains("매수 주문이 대기", sellQuantity + "주", "10,100원 지정가 매도");
        assertThat(bid.path("side").asString()).isEqualTo("BUY");
        assertThat(bidPrice).isEqualTo(10300).isGreaterThanOrEqualTo(sell.path("limitPrice").asInt());
        assertThat(bidQuantity).isEqualTo(4).isLessThan(sellQuantity);
        CurriculumAssertions.assertChoice(steps.get(1), "b",
                String.format(Locale.KOREA, "%d주는 %,d원에 체결", bidQuantity, bidPrice),
                (sellQuantity - bidQuantity) + "주는 대기", "기다리던 매수 가격");
        assertThat(history.path("ordered").asInt()).isEqualTo(20);
        assertThat(history.path("filled").asInt()).isEqualTo(12);
        assertThat(history.path("remaining").asInt()).isEqualTo(remaining).isEqualTo(8);
        assertThat(steps.get(2).instruction()).contains("3주만");
        CurriculumAssertions.assertChoice(steps.get(2), "c", (remaining - 3) + "주를 취소", "남길 3주");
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
        var available = t204.steps().get(5);
        assertThat(available.instruction()).contains("20주", "매도 5주", "매도 4주", "매수 3주");
        CurriculumAssertions.assertChoice(available, "c", "11주", "매도 대기 두 건", "매수 대기는 계산에 넣지");
        assertThat(t205.steps()).extracting(step -> step.answerSpec().type().name())
                .containsExactly("CHOICE", "CHOICE", "CHOICE");
    }
}
