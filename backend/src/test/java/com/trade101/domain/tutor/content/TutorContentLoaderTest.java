package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class TutorContentLoaderTest {
    private final JsonMapper objectMapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    @TempDir
    Path contentDirectory;

    @Test
    @DisplayName("실제 classpath의 개념과 첫 튜토리얼을 불변 모델로 읽는다")
    void loadContent_readsPackagedContent_classpathResourcesPresent() {
        // given
        TutorContentLoader tutorContentLoader = new TutorContentLoader(objectMapper);

        // when
        var concepts = tutorContentLoader.loadConcepts();
        var tutorials = tutorContentLoader.loadTutorials();
        Tutorial tutorial = tutorials.stream().filter(item -> item.id().equals("tutorial-01")).findFirst().orElseThrow();

        // then
        assertThat(concepts).extracting("id").containsExactly(
                "market-order", "limit-order", "sell-order", "take-profit", "stop-loss", "pending-order", "reserved-cash");
        assertThat(tutorial.scenario().stocks()).isNotEmpty();
        assertThat(tutorial.steps()).extracting("type").contains(StepType.INFO, StepType.ACTION);
        assertThat(tutorial.quiz().questions()).hasSize(3);
        assertThat(tutorial.quiz().passScore()).isEqualTo(2);
        assertThatThrownBy(concepts::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(tutorials::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"concepts.json", "tutorials/tutorial-01.json"})
    @DisplayName("알 수 없는 필드는 파일명을 포함한 오류로 거절하고 전역 매퍼 설정은 유지한다")
    void loadContent_rejectsUnknownFields_lenientObjectMapperProvided(String filename) throws IOException {
        // given
        writeContent();
        Path invalidFile = contentDirectory.resolve(filename);
        String content = Files.readString(invalidFile).replaceFirst("\\{", "{\"unknownField\":true,");
        Files.writeString(invalidFile, content);
        TutorContentLoader tutorContentLoader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // when
        Runnable loadContent = filename.equals("concepts.json")
                ? tutorContentLoader::loadConcepts : tutorContentLoader::loadTutorials;

        // then
        assertThatThrownBy(loadContent::run).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(invalidFile.getFileName().toString())
                .hasCauseInstanceOf(tools.jackson.databind.exc.UnrecognizedPropertyException.class);
        assertThat(objectMapper.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)).isFalse();
    }

    @Test
    @DisplayName("JSON 문법이 잘못되면 파일명과 원인을 포함해 로딩에 실패한다")
    void loadTutorials_reportsFilename_malformedJson() throws IOException {
        // given
        writeContent();
        Files.writeString(contentDirectory.resolve("tutorials/tutorial-01.json"), "{");
        TutorContentLoader tutorContentLoader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // when
        // then
        assertThatThrownBy(tutorContentLoader::loadTutorials).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tutorial-01.json").hasCauseInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("개념 파일이 없으면 파일명을 포함해 로딩에 실패한다")
    void loadConcepts_reportsFilename_resourceMissing() {
        // given
        TutorContentLoader tutorContentLoader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // when
        // then
        assertThatThrownBy(tutorContentLoader::loadConcepts).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("concepts.json").hasCauseInstanceOf(IOException.class);
    }

    @Test
    @DisplayName("카탈로그는 튜토리얼을 순서대로 제공하고 없는 ID는 빈 결과를 반환한다")
    void findTutorial_providesSortedImmutableCatalog_resourcesOutOfOrder() throws IOException {
        // given
        writeContent();
        Tutorial second = TutorContentFixtures.tutorial().id("second").order(2).build();
        Files.writeString(contentDirectory.resolve("tutorials/aaa.json"), objectMapper.writeValueAsString(second));
        TutorContentLoader tutorContentLoader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // when
        TutorContentCatalog tutorContentCatalog = new TutorContentCatalog(tutorContentLoader);

        // then
        assertThat(tutorContentCatalog.tutorialsInOrder()).extracting("id").containsExactly("tutorial-test", "second");
        assertThat(tutorContentCatalog.findTutorial("second")).contains(second);
        assertThat(tutorContentCatalog.findTutorial("missing")).isEmpty();
        assertThat(tutorContentCatalog.findConcept("market-order")).contains(TutorContentFixtures.concepts().get(0));
        assertThat(tutorContentCatalog.findConcept("missing")).isEmpty();
        assertThat(tutorContentCatalog.concepts()).isEqualTo(TutorContentFixtures.concepts());
        assertThatThrownBy(() -> tutorContentCatalog.concepts().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> tutorContentCatalog.tutorialsInOrder().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    private void writeContent() throws IOException {
        Files.createDirectories(contentDirectory.resolve("tutorials"));
        Files.writeString(contentDirectory.resolve("concepts.json"), objectMapper.writeValueAsString(TutorContentFixtures.concepts()));
        Files.writeString(contentDirectory.resolve("tutorials/tutorial-01.json"),
                objectMapper.writeValueAsString(TutorContentFixtures.tutorial().build()));
    }
}
