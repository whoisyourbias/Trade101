package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PracticeCatalogTest {
    @Test
    @DisplayName("운영과 같은 개념 ID를 쓰더라도 연습 자료만 읽는다")
    void load_isolatesPractice_overlappingConcepts() {
        // given
        var loader = new PracticeCatalog();

        // when
        var catalog = new TutorContentCatalog(loader);

        // then
        assertThat(catalog.concepts()).hasSize(6);
        assertThat(catalog.tutorialsInOrder()).extracting(t -> t.id())
                .containsExactlyInAnyOrder("live", "materials", "t25", "t31", "t51", "pnl41", "pnl42", "pnl44", "pnlBig");
    }
}
