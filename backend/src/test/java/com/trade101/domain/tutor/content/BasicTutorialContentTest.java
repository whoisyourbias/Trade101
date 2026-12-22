package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.sandbox.TutorialAttempts;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
    @DisplayName("첫 거래에서 시세표의 현재가 10,000원 칸을 짚는다")
    void load_selectsCurrentPrice_firstTrade() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("1-1", directory).steps().get(0);

        // when
        var quote = step.material().data().rows().get(0);

        // then
        assertThat(quote.path("price").asInt()).isEqualTo(10000);
        assertThat(step.expectedAnswer().targetId()).isEqualTo("price");
        CurriculumAssertions.assertTarget(step, quote, "price");
    }

    @Test
    @DisplayName("수량을 바꾸면 다시 확인할 금액은 5주 전체의 주문금액 50,000원이다")
    void load_identifiesOrderTotal_quantityChange() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("1-1", directory).steps().get(1);
        var order = step.material().data().rows().get(0);

        // when
        int price = order.path("limitPrice").asInt();
        int quantity = order.path("quantity").asInt();
        String total = String.format(Locale.KOREA, "주문금액 %,d원", price * quantity);

        // then
        assertThat(price).isEqualTo(10000);
        assertThat(quantity).isEqualTo(5);
        assertThat(step.instruction()).contains("주당 10,000원", "5주", total, "수량만");
        CurriculumAssertions.assertChoice(step, "total", total, "주식 전체");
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
        assertThat(step.answerSpec().choices()).extracting(choice -> choice.id())
                .containsExactlyInAnyOrder("three", "five", "two");
        assertThat(step.answerSpec().choices()).allSatisfy(choice ->
                assertThat(choice.text()).matches("[235]주\\. .+").doesNotContain("매도", "매수"));
        CurriculumAssertions.assertChoice(step, "two", (held - target) + "주.", "지금 가진 " + held + "주",
                "남길 " + target + "주", "차이만큼 거래");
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
        assertThat(basis.material().data().rows()).isEqualTo(quotes);
        assertThat(quotes).hasSize(2).allSatisfy(row -> {
            int previous = row.path("previousClose").asInt();
            int price = row.path("price").asInt();
            assertThat(previous).isEqualTo(10000);
            assertThat(price).isEqualTo(10500);
            assertThat(row.path("changeRate").asDouble()).isEqualTo(100.0 * (price - previous) / previous)
                    .isEqualTo(5.0);
        });
        CurriculumAssertions.assertChoice(rate, "market", "종목", "등락률");
        CurriculumAssertions.assertChoice(basis, "previous", "전일 종가", "현재가");
    }
}
