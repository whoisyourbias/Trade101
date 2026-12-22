package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class CurationRevisionTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "CURATION_REVISIONS", matches = ".+")
    @DisplayName("승인 전 각 수정 수업은 실제 콘텐츠 로더의 형식 검사와 모범 주문 경로 재생을 통과한다")
    void loadTutorialSources_validatesEachTutorial_revisionDirectories() throws IOException {
        // given
        var root = Path.of(System.getenv("CURATION_REVISIONS"));
        try (var directories = Files.list(root)) {
            var candidates = directories.filter(Files::isDirectory).toList();

            // when
            var catalogs = candidates.stream()
                    .map(path -> CurriculumCatalog.all(path.toUri().toString()))
                    .toList();

            // then
            assertThat(catalogs).isNotEmpty().allSatisfy(catalog ->
                    assertThat(catalog.tutorialsInOrder()).hasSize(1));
        }
    }
}
