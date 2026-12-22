package com.trade101.domain.tutor.content;

import static com.trade101.domain.tutor.content.CurriculumAssertions.assertTarget;
import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.Step;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

class ChartTutorialContentTest {
    @TempDir
    Path directory;

    @ParameterizedTest
    @CsvSource({"s1, high, 10800", "s2, low, 10100"})
    @DisplayName("일봉의 고가와 저가는 문제에서 지정한 날짜의 해당 칸만 정답이다")
    void load_matchesRequestedDate_dailyPrices(String stepId, String field, int price) throws IOException {
        // given
        var step = chartStep("5-1", stepId);

        // when
        var day = step.material().data().rows().stream()
                .filter(row -> row.path("date").asString().equals("2026-12-21")).toList();

        // then
        assertThat(step.instruction()).contains("12월 21일");
        assertThat(day).hasSize(1);
        assertThat(day.get(0).path(field).asInt()).isEqualTo(price);
        assertTarget(step, day.get(0), field);
    }

    @ParameterizedTest
    @CsvSource({"5-2, s1, volume", "5-3, s1, open", "5-3, s2, close", "5-3, s3, high", "5-3, s4, low"})
    @DisplayName("최대 거래량과 주봉 가격은 공개된 일봉에서 한 칸으로 결정된다")
    void load_matchesUniqueCell_volumeAndWeeklyPrices(String lesson, String stepId, String field) throws IOException {
        // given
        var step = chartStep(lesson, stepId);
        var rows = step.material().data().rows();
        Comparator<JsonNode> byDate = Comparator.comparing(row -> row.path("date").asString());
        Comparator<JsonNode> byValue = Comparator.comparingInt(row -> row.path(field).asInt());

        // when
        var order = switch (field) {
            case "open" -> byDate;
            case "close" -> byDate.reversed();
            case "low" -> byValue;
            case "high", "volume" -> byValue.reversed();
            default -> throw new IllegalArgumentException(field);
        };
        var first = rows.stream().min(order).orElseThrow();

        // then
        assertThat(rows).filteredOn(row -> order.compare(row, first) == 0).hasSize(1);
        assertTarget(step, first, field);
    }

    @ParameterizedTest
    @CsvSource({
            "5-2, s2, 10100, 10220, below, 5일선 아래",
            "5-3, s6, 9600, 9930, mean, 종가는 그날 마지막 가격이고 5일선은 월~금 종가의 평균"
    })
    @DisplayName("종가와 5일선 비교 문항의 보기는 해당 차트의 최근 다섯 종가와 일치한다")
    void load_matchesClosingPrices_movingAverageQuestion(String lesson, String stepId, int expectedClose,
            int expectedMean, String choice, String explanation) throws IOException {
        // given
        var step = chartStep(lesson, stepId);
        var rows = step.material().data().rows();

        // when
        var last = rows.get(rows.size() - 1);
        int close = last.path("close").asInt();
        double mean = fiveDayAverage(rows);

        // then
        assertThat(rows).extracting(row -> row.path("date").asString()).isSorted().doesNotHaveDuplicates();
        assertThat(close).isEqualTo(expectedClose);
        assertThat(mean).isEqualTo(expectedMean).isGreaterThan(close);
        assertThat(last.path("movingAverage").asDouble()).isEqualTo(mean);
        CurriculumAssertions.assertChoice(step, choice, explanation);
    }

    @Test
    @DisplayName("5일선 아래라는 근거는 같은 날 종가와 최근 다섯 종가의 평균을 비교해야 한다")
    void load_explainsClosingPosition_lastTradingDay() throws IOException {
        // given
        var step = chartStep("5-2", "s2");
        var rows = step.material().data().rows();

        // when
        int close = rows.get(rows.size() - 1).path("close").asInt();
        double mean = fiveDayAverage(rows);
        String reason = String.format(Locale.KOREA, "종가 %,d원이 5일선 %,.0f원보다 낮", close, mean);

        // then
        assertThat(mean).isGreaterThan(close);
        assertThat(step.answerSpec().choices()).extracting(choice -> choice.id())
                .containsExactlyInAnyOrder("above", "below", "equal");
        CurriculumAssertions.assertChoice(step, "below", "5일선 아래", reason);
        assertThat(step.feedback().incorrect()).doesNotContain("아래", "낮", "10,100", "10,220");
    }

    private double fiveDayAverage(List<JsonNode> rows) {
        assertThat(rows).hasSizeGreaterThanOrEqualTo(5);
        return rows.stream().skip(rows.size() - 5).mapToInt(row -> row.path("close").asInt())
                .average().orElseThrow();
    }

    private Step chartStep(String lesson, String stepId) throws IOException {
        return CurriculumCatalog.lesson(lesson, directory).steps().stream()
                .filter(step -> step.id().equals(stepId)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("차트 수업의 공개 자료와 개념별 퀴즈를 검증한다")
    void load_matchesContract_chartLessons() throws IOException {
        // given
        var t501 = CurriculumCatalog.lesson("5-1", directory);
        var t502 = CurriculumCatalog.lesson("5-2", directory);
        var t503 = CurriculumCatalog.lesson("5-3", directory);

        // when
        CurriculumAssertions.check(t501);
        CurriculumAssertions.check(t502);
        CurriculumAssertions.check(t503);

        // then
        assertThat(t501.concepts().size() + t502.concepts().size() + t503.concepts().size()).isEqualTo(6);
        var days = t501.steps().get(3).material().data().rows();
        assertThat(days.get(0).path("close").asInt()).isEqualTo(10000);
        assertThat(days.get(1).path("open").asInt()).isEqualTo(10500);
        assertThat(days.get(1).path("close").asInt()).isEqualTo(10300);
        assertThat(CurriculumExpectations.AREAS.get(t501.steps().get(3).concept())).isEqualTo(LearningArea.BASIC);
        var volume = t502.steps().get(0).material().data().rows();
        assertThat(volume.stream().mapToInt(row -> row.path("volume").asInt()).max().orElseThrow()).isEqualTo(900);
        assertThat(volume.get(4).path("volume").asInt()).isEqualTo(900);
        var week = t503.steps().get(0).material().data().rows();
        assertThat(week).allSatisfy(row -> assertThat(row.path("open").asInt()).isLessThan(row.path("close").asInt()));
        assertThat(week.get(0).path("open").asInt()).isEqualTo(10000);
        assertThat(week.get(4).path("close").asInt()).isEqualTo(9600);
        assertThat(week.stream().mapToInt(row -> row.path("high").asInt()).max().orElseThrow()).isEqualTo(10250);
        assertThat(week.stream().mapToInt(row -> row.path("low").asInt()).min().orElseThrow()).isEqualTo(9480);
        assertThat(fiveDayAverage(volume)).isEqualTo(10220).isEqualTo(volume.get(5).path("movingAverage").asDouble());
        assertThat(fiveDayAverage(week)).isEqualTo(9930).isEqualTo(week.get(4).path("movingAverage").asDouble());
    }
}
