package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.sandbox.TutorialAttempts;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

class BasicTutorialContentTest {
    @TempDir
    Path directory;

    @Test
    @DisplayName("기본 용어 수업의 공개 자료와 개념별 퀴즈를 검증한다")
    void load_matchesContract_basicLessons() throws IOException {
        // given
        var t101 = CurriculumCatalog.lesson("1-1", directory);
        var t102 = CurriculumCatalog.lesson("1-2", directory);

        // when
        CurriculumAssertions.check(t101);
        CurriculumAssertions.check(t102);

        // then
        assertThat(t101.concepts().size() + t102.concepts().size()).isEqualTo(6);
        assertThat(t101.steps().get(5).instruction()).doesNotContain("매도", "2주");
        assertThat(t101.quiz().questions()).hasSize(5);
    }

    @Test
    @DisplayName("시세표의 현재가와 전일 종가 중 현재가로 3주의 주문금액을 계산한다")
    void load_usesCurrentPrice_firstTrade() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("1-1", directory).steps().get(0);

        // when
        var quote = step.material().data().rows().get(0);

        // then
        int price = quote.path("price").asInt();
        assertThat(price).isEqualTo(12300).isNotEqualTo(quote.path("previousClose").asInt());
        assertThat(step.instruction()).contains("3주", "가장 최근 거래");
        CurriculumAssertions.assertChoice(step, "c", String.format(Locale.KOREA, "%,d원", price * 3), "12,300원");
    }

    @Test
    @DisplayName("지정가 매수 수량만 5주에서 3주로 바꾸면 가격은 같고 주문금액만 줄어든다")
    void load_identifiesOrderTotal_quantityChange() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("1-1", directory).steps().get(1);
        var order = step.material().data().rows().get(0);

        // when
        int price = order.path("limitPrice").asInt();
        int quantity = order.path("quantity").asInt();

        // then
        assertThat(price).isEqualTo(8000);
        assertThat(quantity).isEqualTo(5);
        assertThat(step.instruction()).contains("지정가 매수", quantity + "주에서 3주");
        CurriculumAssertions.assertChoice(step, "b", String.format(Locale.KOREA, "가격 %,d원, 금액 %,d원", price, price * 3));
    }

    @Test
    @DisplayName("주문서에는 현재 보유량과 거래 후 남길 수량의 차이를 입력한다")
    void load_distinguishesOrderQuantity_targetHolding() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("1-1", directory);
        var step = lesson.steps().get(4);
        var throughPurchase = TutorialAttempts.correct(lesson).subList(0, 3);
        int target = 3;

        // when
        var bought = new TutorialSandbox().replay(lesson, throughPurchase).portfolio();
        int held = bought.holdings().get(0).quantity();

        // then
        assertThat(held).isEqualTo(5);
        assertThat(step.instruction()).contains(target + "주", "수량").doesNotContain("매도", "매수");
        CurriculumAssertions.assertChoice(step, "a", "많으면 차이만큼 팔고", "적으면 차이만큼 사요");
        assertThat(step.feedback().correct()).contains(held + "주에서 " + (held - target) + "주를 팔면 " + target + "주");
    }

    @Test
    @DisplayName("매입가가 서로 달라도 두 시세표의 등락률은 모두 전일 종가 대비 5%다")
    void load_usesPreviousClose_differentPurchasePrices() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("1-2", directory);
        var rate = lesson.steps().get(0);
        var basis = lesson.steps().get(1);

        // when
        var quotes = rate.material().data().rows();

        // then
        assertThat(rate.instruction()).containsSubsequence("첫째 행", "9,000원", "둘째 행", "11,000원", "+5%");
        assertThat(basis.instruction()).contains("17,500원", "23,000원", "등락률 5%");
        assertRates(quotes, 10000, 10500);
        assertRates(basis.material().data().rows(), 20000, 21000);
        CurriculumAssertions.assertChoice(rate, "market", "종목", "등락률");
        CurriculumAssertions.assertChoice(basis, "b", "20,000원에서 21,000원", "이익", "손실");
    }

    private void assertRates(List<JsonNode> quotes, int previous, int price) {
        assertThat(quotes).hasSize(2).allSatisfy(row -> {
            assertThat(row.path("previousClose").asInt()).isEqualTo(previous);
            assertThat(row.path("price").asInt()).isEqualTo(price);
            assertThat(row.path("changeRate").asDouble()).isEqualTo(100.0 * (price - previous) / previous)
                    .isEqualTo(5.0);
        });
    }
}
