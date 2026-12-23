package com.trade101.domain.tutor.content;

import static com.trade101.domain.tutor.content.CurriculumAssertions.assertChoice;
import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.LearningArea;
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
    @CsvSource({"0, high, 10800, c, 고가", "1, low, 10100, d, 저가"})
    @DisplayName("지정한 날짜의 고가와 저가로 장중 거래 가격의 범위를 판단한다")
    void load_matchesRequestedDate_dailyPrices(int index, String field, int price, String choice, String label)
            throws IOException {
        // given
        var step = CurriculumCatalog.lesson("5-1", directory).steps().get(index);

        // when
        var day = step.material().data().rows().stream()
                .filter(row -> row.path("date").asString().equals("2026-12-21")).toList();

        // then
        assertThat(step.instruction()).contains("12월 21일");
        assertThat(day).hasSize(1);
        assertThat(day.get(0).path(field).asInt()).isEqualTo(price);
        assertChoice(step, choice, label, String.format(Locale.KOREA, "%,d원", price));
    }

    @Test
    @DisplayName("거래량이 가장 많은 날에도 종가는 직전 거래일보다 낮을 수 있다")
    void load_comparesPreviousClose_maximumVolume() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("5-2", directory).steps().get(0);
        var rows = step.material().data().rows();

        // when
        var peak = rows.stream().max(Comparator.comparingInt(row -> row.path("volume").asInt())).orElseThrow();

        // then
        assertThat(rows).filteredOn(row -> row.path("volume").asInt() == 900).containsExactly(peak);
        assertThat(peak.path("date").asString()).isEqualTo("2026-12-16");
        assertThat(peak.path("close").asInt()).isLessThan(rows.get(rows.indexOf(peak) - 1).path("close").asInt());
        assertChoice(step, "c", "16일", "내렸어요");
    }

    @ParameterizedTest
    @CsvSource({
            "0, open, 2026-12-15, 9900, c, 12/15 시가",
            "1, close, 2026-12-17, 9630, b, 목요일",
            "2, high, 2026-12-15, 10250, c, 화요일 고가",
            "3, low, 2026-12-17, 9480, d, 주봉 저가"
    })
    @DisplayName("휴장일과 지난주 자료를 구별해 이번 주의 시가·종가와 장중 최고·최저가를 고른다")
    void load_selectsWeeklyPrice_dailyRows(int index, String field, String date, int price, String id, String evidence)
            throws IOException {
        // given
        var step = CurriculumCatalog.lesson("5-3", directory).steps().get(index);
        var week = step.material().data().rows().stream()
                .filter(row -> row.path("date").asString().compareTo("2026-12-14") >= 0).toList();
        Comparator<JsonNode> byDate = Comparator.comparing(row -> row.path("date").asString());
        Comparator<JsonNode> byValue = Comparator.comparingInt(row -> row.path(field).asInt());

        // when
        var order = switch (field) {
            case "open" -> byDate;
            case "close" -> byDate.reversed();
            case "low" -> byValue;
            case "high" -> byValue.reversed();
            default -> throw new IllegalArgumentException(field);
        };
        var first = week.stream().min(order).orElseThrow();

        // then
        assertThat(week).filteredOn(row -> order.compare(row, first) == 0).hasSize(1);
        assertThat(first.path("date").asString()).isEqualTo(date);
        assertThat(first.path(field).asInt()).isEqualTo(price);
        assertChoice(step, id, evidence);
    }

    @Test
    @DisplayName("종가가 올라도 같은 날의 5일선과 비교하면 위에서 아래로 내려올 수 있다")
    void load_comparesBothClosingPrices_movingAverage() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("5-2", directory).steps().get(1);
        var rows = step.material().data().rows();

        // when
        var previous = rows.get(rows.size() - 2);
        var last = rows.get(rows.size() - 1);
        double previousMean = fiveDayAverage(rows.subList(0, rows.size() - 1));
        double lastMean = fiveDayAverage(rows);

        // then
        assertThat(rows).extracting(row -> row.path("date").asString()).isSorted().doesNotHaveDuplicates();
        assertThat(previousMean).isEqualTo(10010).isEqualTo(previous.path("movingAverage").asDouble());
        assertThat(lastMean).isEqualTo(10130).isEqualTo(last.path("movingAverage").asDouble());
        assertThat(previous.path("close").asDouble()).isGreaterThan(previousMean);
        assertThat(last.path("close").asDouble()).isGreaterThan(previous.path("close").asDouble()).isLessThan(lastMean);
        assertChoice(step, "a", "18일은 위", "21일은 아래");
        assertThat(step.feedback().incorrect()).doesNotContain("아래", "낮", "10,100", "10,130");
    }

    @Test
    @DisplayName("새 거래일의 5일선은 가장 오래된 종가를 빼고 새 종가를 넣어 계산한다")
    void load_rollsClosingWindow_nextTradingDay() throws IOException {
        // given
        var step = CurriculumCatalog.lesson("5-3", directory).steps().get(5);
        var rows = step.material().data().rows();

        // when
        double mean = fiveDayAverage(rows);
        var last = rows.get(4);

        // then
        assertThat(rows).hasSize(5);
        assertThat(mean).isEqualTo(9900).isEqualTo(last.path("movingAverage").asDouble())
                .isEqualTo(last.path("close").asDouble());
        assertThat(rows.get(0).path("close").asInt()).isEqualTo(10200);
        assertThat(step.instruction()).contains("9,700원");
        assertChoice(step, "c", "10,200원을 빼고", "9,700원을 넣어요");
    }

    private double fiveDayAverage(List<JsonNode> rows) {
        assertThat(rows).hasSizeGreaterThanOrEqualTo(5);
        return rows.stream().skip(rows.size() - 5).mapToInt(row -> row.path("close").asInt())
                .average().orElseThrow();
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
        assertThat(days.get(1).path("close").asInt()).isGreaterThan(days.get(1).path("open").asInt())
                .isLessThan(days.get(0).path("close").asInt());
        assertChoice(t501.steps().get(3), "b", "양봉", "하락");
        assertThat(CurriculumExpectations.AREAS.get(t501.steps().get(3).concept())).isEqualTo(LearningArea.BASIC);
        var volume = t502.steps().get(2).material().data().rows();
        assertThat(volume.stream().mapToInt(row -> row.path("volume").asInt()).max().orElseThrow()).isEqualTo(900);
        assertThat(volume.get(5).path("volume").asInt()).isEqualTo(900);
        var week = t503.steps().get(4).material().data().rows();
        assertChoice(t502.steps().get(2), "b", "770주", "종가는 내렸어요");
        assertChoice(t503.steps().get(4), "a", "낮게 출발", "상승폭");
        assertThat(week).allSatisfy(row -> assertThat(row.path("open").asInt()).isLessThan(row.path("close").asInt()));
        assertThat(week.get(0).path("open").asInt()).isEqualTo(10000);
        assertThat(week.get(4).path("close").asInt()).isEqualTo(9600);
        assertThat(week.stream().mapToInt(row -> row.path("high").asInt()).max().orElseThrow()).isEqualTo(10250);
        assertThat(week.stream().mapToInt(row -> row.path("low").asInt()).min().orElseThrow()).isEqualTo(9480);
        assertThat(fiveDayAverage(volume)).isEqualTo(10220).isEqualTo(volume.get(5).path("movingAverage").asDouble());
        assertThat(fiveDayAverage(week)).isEqualTo(9930).isEqualTo(week.get(4).path("movingAverage").asDouble());
    }
}
