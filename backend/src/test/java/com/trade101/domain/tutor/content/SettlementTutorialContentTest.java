package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.Choice;
import java.io.IOException;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
    @DisplayName("결제일이 같아 매도대금을 바로 재사용할 수 있어도 출금가능금액은 0원이다")
    void load_selectsOrderableCash_beforeSettlement() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("3-4", directory).steps().get(0);

        // when
        var sale = step.material().data().rows().get(0);

        // then
        assertThat(step.instruction()).contains("결제일이 같으면", "매도대금", "바로 재사용할 수", "매도 직후");
        assertThat(sale.path("availableCash").asInt()).isEqualTo(100000);
        assertThat(sale.path("withdrawableCash").asInt()).isZero();
        assertThat(step.expectedAnswer().targetId()).isEqualTo("orderable");
        CurriculumAssertions.assertTarget(step, sale, "availableCash");
    }

    @Test
    @DisplayName("두 거래를 같은 날 결제하면 매도대금에서 재매수 대금을 뺀 5만 원만 출금할 수 있다")
    void load_explainsNetWithdrawal_afterRepurchase() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("3-4", directory);
        var sale = lesson.steps().get(0).material().data().rows().get(0);
        var step = lesson.steps().get(1);
        var settlement = step.material().data().rows().get(0);

        // when
        int net = sale.path("availableCash").asInt() - 50000;

        // then
        assertThat(step.instruction()).contains("매도대금 100,000원", "50,000원으로", "같은 날", "결제");
        assertThat(settlement.path("date").asString()).isGreaterThan(sale.path("date").asString());
        assertThat(settlement.path("withdrawableCash").asInt()).isEqualTo(net).isEqualTo(50000);
        CurriculumAssertions.assertChoice(step, "net", "매도대금", "매수 대금", "지급");
    }

    @ParameterizedTest
    @CsvSource({"0, fee, 300", "1, tax, 2002"})
    @DisplayName("정산서에서 양쪽 수수료 합계와 매도 거래세를 서로 다른 칸으로 구별한다")
    void load_selectsChargedAmount_exampleStatement(int index, String field, int amount) throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("3-2", directory);
        var step = lesson.steps().get(index);

        // when
        var statement = step.material().data().rows().get(0);

        // then
        assertThat(lesson.steps().get(0).instruction()).contains("가상 수수료", "각각 150원");
        assertThat(lesson.steps().get(1).instruction()).contains("이 예시에서만", "매도 대금", "0.2%");
        assertThat(statement.path(field).asInt()).isEqualTo(amount);
        CurriculumAssertions.assertTarget(step, statement, field);
    }

    @ParameterizedTest
    @CsvSource({"0, A, TUESDAY", "1, B, WEDNESDAY"})
    @DisplayName("매도 다음 두 번째 영업일과 출금가능금액이 처음 10만 원으로 늘어나는 칸을 짚는다")
    void load_selectsSettlementAndFirstWithdrawal_accountHolidays(int index, String account, DayOfWeek expectedDay)
            throws IOException {
        // given
        var steps = CurriculumCatalog.lesson("3-3", directory).steps();
        var calendar = steps.get(index);
        var withdrawal = steps.get(index + 2);
        var balances = withdrawal.material().data().rows();

        // when
        var businessDays = calendar.material().data().rows().stream().skip(1)
                .filter(day -> day.path("isBusinessDay").asBoolean()).toList();
        var settlement = businessDays.get(1);
        String date = settlement.path("date").asString();
        var firstWithdrawal = balances.stream()
                .filter(day -> day.path("withdrawableCash").asInt() != 0).findFirst().orElseThrow();

        // then
        assertThat(calendar.instruction()).contains(account + " 계좌");
        assertThat(withdrawal.instruction()).contains(account + " 계좌");
        assertThat(LocalDate.parse(date).getDayOfWeek()).isEqualTo(expectedDay);
        assertThat(balances.get(0).path("withdrawableCash").asInt()).isZero();
        assertThat(firstWithdrawal.path("withdrawableCash").asInt()).isEqualTo(100000);
        assertThat(firstWithdrawal.path("date").asString()).isEqualTo(date);
        assertThat(calendar.expectedAnswer().targetId()).isEqualTo(date);
        assertThat(withdrawal.expectedAnswer().targetId()).isEqualTo(date);
        CurriculumAssertions.assertTarget(calendar, settlement, "date");
        CurriculumAssertions.assertTarget(withdrawal, firstWithdrawal, "withdrawableCash");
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
        var row = t302.steps().get(0).material().data().rows().get(0);
        assertThat(row.path("grossProfit").asInt() - row.path("fee").asInt() - row.path("tax").asInt())
                .isEqualTo(-1302).isEqualTo(row.path("netProfit").asInt());
        assertThat(t302.steps()).allSatisfy(step -> assertThat(step.material().data().rows()).containsExactly(row));
    }
}
