package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.Choice;
import java.io.IOException;
import java.nio.file.Path;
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
        assertThat(t302.steps().get(0).instruction()).contains("가상", "150원");
        for (int i = 0; i < 2; i++) {
            var calendar = t303.steps().get(i);
            var businessDays = calendar.material().data().rows().stream().skip(1)
                    .filter(day -> day.path("isBusinessDay").asBoolean()).toList();
            var date = businessDays.get(1).path("date").asString();
            var withdrawal = t303.steps().get(i + 2);
            var first = withdrawal.material().data().rows().stream()
                    .filter(day -> day.path("withdrawableCash").asInt() > 0).findFirst().orElseThrow();
            assertThat(first.path("date").asString()).isEqualTo(date);
            assertThat(first.path("withdrawableCash").asInt()).isEqualTo(100000);
            assertThat(calendar.expectedAnswer().targetId()).isEqualTo(date);
            assertThat(withdrawal.expectedAnswer().targetId()).isEqualTo(date);
        }
        assertThat(t304.steps().get(0).expectedAnswer().targetId()).isEqualTo("orderable");
        assertThat(t304.steps().get(1).instruction()).contains("50,000", "결제");
    }
}
