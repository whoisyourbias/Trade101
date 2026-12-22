package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.LearningArea;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChartTutorialContentTest {
    @TempDir
    Path directory;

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
        for (var rows : java.util.List.of(volume, week)) {
            var mean = rows.stream().skip(rows.size() - 5).mapToInt(row -> row.path("close").asInt())
                    .average().orElseThrow();
            assertThat(mean).isEqualTo(rows.size() == 6 ? 10220 : 9930);
            assertThat(rows.get(rows.size() - 1).path("movingAverage").asDouble()).isEqualTo(mean);
        }
    }
}
