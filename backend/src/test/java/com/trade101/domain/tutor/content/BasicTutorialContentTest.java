package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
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
        assertThat(t101.steps().get(0).expectedAnswer().targetId()).isEqualTo("price");
        assertThat(t101.steps().get(1).instruction()).contains("수량", "금액");
        assertThat(t101.steps().get(4).instruction()).contains("3주", "수량");
        assertThat(t101.steps().get(5).instruction()).doesNotContain("매도", "2주");
        assertThat(t101.quiz().questions()).hasSize(5);
        assertThat(t102.steps().get(0).material().data().rows()).hasSize(2).allSatisfy(row -> {
            assertThat(row.path("price").asInt()).isEqualTo(10500);
            assertThat(row.path("previousClose").asInt()).isEqualTo(10000);
            assertThat(row.path("changeRate").asInt()).isEqualTo(5);
        });
        assertThat(t102.steps().get(1).expectedAnswer().choiceId()).isEqualTo("previous");
    }
}
