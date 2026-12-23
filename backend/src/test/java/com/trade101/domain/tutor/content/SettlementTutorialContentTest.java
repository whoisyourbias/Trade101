package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.Choice;
import com.trade101.domain.tutor.content.model.Step;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettlementTutorialContentTest {
    @TempDir
    Path directory;

    @Test
    @DisplayName("첫 주문 안내에서 증거금률과 비용을 확인하고 예약 이유는 직접 판단한다")
    void load_showsAccountTerms_beforeFirstOrder() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("3-1", directory);

        // when
        var first = lesson.steps().get(0);

        // then
        assertThat(first.id()).isEqualTo("a");
        assertThat(first.instruction()).contains("증거금률은 100%", "거래 비용은 0원")
                .doesNotContain("예약", "묶어", "38,000", "62,000");
    }

    @Test
    @DisplayName("매수 대기 중인 잔고와 체결 직후 잔고를 구분하는 보기가 하나다")
    void load_distinguishesPendingAndFilledBalances_firstSettlementQuiz() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("3-1", directory);
        var question = lesson.quiz().questions().get(0);

        // when
        var choices = question.choices().stream()
                .filter(choice -> choice.text().equals("80,000원·0주 → 56,000원·3주")).toList();

        // then
        assertThat(question.question()).contains("예약액 포함", "대기 중", "체결 직후", "8,000원", "3주");
        assertThat(choices).extracting(Choice::id).containsExactly(question.answerId());
        assertThat(question.explanation()).contains("예약", "24,000원", "체결", "56,000원", "3주");
    }

    @Test
    @DisplayName("매도 직후 6만 원은 주문 한도 이내지만 출금 한도를 넘는다")
    void load_distinguishesAvailableAmounts_beforeSettlement() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("3-4", directory).steps().get(0);

        // when
        var sale = step.material().data().rows().get(0);

        // then
        assertThat(step.instruction()).contains("결제일이 같으면", "매도대금", "60,000원", "매도 직후");
        assertThat(sale.path("availableCash").asInt()).isEqualTo(90000).isGreaterThanOrEqualTo(60000);
        assertThat(sale.path("withdrawableCash").asInt()).isEqualTo(20000).isLessThan(60000);
        CurriculumAssertions.assertChoice(step, "b", "매수만 가능", "은행 송금 한도를 넘");
    }

    @Test
    @DisplayName("같은 날 매도한 10만 원에서 매수 대금 3만 원을 빼고 결제하면 7만 원만 출금할 수 있다")
    void load_explainsNetWithdrawal_afterRepurchase() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("3-4", directory).steps().get(1);
        var settlement = step.material().data().rows().get(0);

        // when
        int net = 100000 - 30000;

        // then
        assertThat(step.instruction()).contains("100,000원", "30,000원", "같은 날", "결제");
        assertThat(settlement.path("withdrawableCash").asInt()).isEqualTo(net);
        CurriculumAssertions.assertChoice(step, "a", "매도대금", "매수 대금", "지급");
    }

    @Test
    @DisplayName("표와 다른 거래에서 수수료는 양쪽 모두, 거래세는 매도 대금으로 계산한다")
    void load_computesTradingCosts_independentExamples() throws IOException {
        // given
        var steps = CurriculumCatalog.lesson("3-2", directory).steps();
        var flat = steps.get(0);
        var loss = steps.get(1);

        // when
        int roundTripCosts = 150 * 2 + 10000 * 100 * 2 / 1000;
        int tax = 9900 * 100 * 2 / 1000;

        // then
        assertThat(flat.instruction()).contains("같은 10,000원", "100주", "150원씩", "0.2%");
        assertThat(loss.instruction()).contains("9,900원", "100주", "0.2%");
        CurriculumAssertions.assertChoice(flat, "a", String.format(Locale.KOREA, "-%,d원", roundTripCosts),
                "수수료 300원", "세금 2,000원");
        CurriculumAssertions.assertChoice(loss, "c", String.format(Locale.KOREA, "%,d원", tax), "판 금액 990,000원");
    }

    @Test
    @DisplayName("매도일을 제외하고 휴장일을 건너뛴 두 번째 영업일이 결제일이다")
    void load_countsTwoBusinessDays_differentCalendars() throws IOException {
        // given
        var steps = CurriculumCatalog.lesson("3-3", directory).steps();
        var first = steps.get(0);
        var second = steps.get(1);

        // when
        var firstDate = settlementDate(first, LocalDate.of(2026, 12, 11));
        var secondDate = settlementDate(second, LocalDate.of(2026, 12, 17));

        // then
        assertThat(first.instruction()).contains("A 계좌", "11일(금)");
        assertThat(second.instruction()).contains("B 계좌", "17일(목)");
        assertThat(firstDate).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(secondDate).isEqualTo(LocalDate.of(2026, 12, 22));
        CurriculumAssertions.assertChoice(first, "c", "15일(화)", "14일(월)");
        CurriculumAssertions.assertChoice(second, "b", "22일(화)", "18일(금)");
    }

    private LocalDate settlementDate(Step calendar, LocalDate saleDate) {
        return calendar.material().data().rows().stream()
                .filter(row -> row.path("isBusinessDay").asBoolean())
                .map(row -> LocalDate.parse(row.path("date").asString()))
                .filter(date -> date.isAfter(saleDate)).skip(1).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("매도대금을 나누어 받는 경우 송금액을 충족하는 첫 결제일까지 기다린다")
    void load_checksWithdrawalLimit_splitSettlement() throws IOException {
        // given
        var steps = CurriculumCatalog.lesson("3-3", directory).steps();
        var friday = steps.get(2).material().data().rows().get(1);
        var balances = steps.get(3).material().data().rows();

        // when
        var partial = balances.get(balances.size() - 1);

        // then
        assertThat(friday.path("date").asString()).isEqualTo("2026-12-11");
        assertThat(friday.path("withdrawableCash").asInt()).isEqualTo(20000).isLessThan(50000);
        CurriculumAssertions.assertChoice(steps.get(2), "b", "20,000원", "30,000원이 모자라");
        assertThat(steps.get(3).instruction()).contains("14일(월)", "40,000원", "70,000원");
        assertThat(partial.path("date").asString()).isEqualTo("2026-12-15");
        assertThat(partial.path("withdrawableCash").asInt()).isEqualTo(60000).isLessThan(70000);
        CurriculumAssertions.assertChoice(steps.get(3), "d", "16일(수)", "나중에 판 대금");
    }

    @Test
    @DisplayName("결제 수업의 공개 자료와 개념별 퀴즈를 검증한다")
    void load_matchesContract_settlementLessons() throws IOException {
        // given
        var t301 = CurriculumCatalog.lesson("3-1", directory);
        var t302 = CurriculumCatalog.lesson("3-2", directory);
        var t303 = CurriculumCatalog.lesson("3-3", directory);
        var t304 = CurriculumCatalog.lesson("3-4", directory);

        // when
        CurriculumAssertions.check(t301);
        CurriculumAssertions.check(t302);
        CurriculumAssertions.check(t303);
        CurriculumAssertions.check(t304);

        // then
        for (var step : t302.steps()) {
            var row = step.material().data().rows().get(0);
            assertThat(row.path("grossProfit").asInt() - row.path("fee").asInt() - row.path("tax").asInt())
                    .isEqualTo(row.path("netProfit").asInt());
        }
        var corrected = t302.steps().get(2);
        var row = corrected.material().data().rows().get(0);
        assertThat(corrected.instruction()).contains("거래세를 800원");
        assertThat(row.path("grossProfit").asInt() - row.path("fee").asInt() - 800).isEqualTo(-200);
        CurriculumAssertions.assertChoice(corrected, "d", "200원 손실", "수수료와 거래세");
    }
}
