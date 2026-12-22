package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OrderTutorialContentTest {
    @TempDir
    Path directory;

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
        var book = t201.steps().get(0).material().data().rows();
        assertThat(book.get(0).path("price").asInt()).isEqualTo(10000);
        assertThat(book.get(1).path("price").asInt()).isEqualTo(9950);
        assertThat(t202.steps().get(1).material().data().rows().get(1).path("remaining").asInt()).isEqualTo(6);
        assertThat(t203.steps().get(1).material().data().rows().get(1).path("remaining").asInt()).isEqualTo(4);
        assertThat(t204.steps().get(5).expectedAnswer().field()).isEqualTo("availableQuantity");
        assertThat(t205.steps()).extracting(step -> step.answerSpec().type().name())
                .containsExactly("SELECT", "CHOICE", "NUMBER");
        assertThat(t205.steps().get(0).expectedAnswer().targetId()).isEqualTo("sell-price");
        assertThat(t205.steps().get(1).expectedAnswer().choiceId()).isEqualTo("prior-bid");
        assertThat(t205.steps().get(2).expectedAnswer().value()).isZero();
    }
}
