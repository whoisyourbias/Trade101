package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class CurriculumCatalogTest {
    @TempDir
    Path directory;

    @Test
    @DisplayName("선택한 수업만 읽되 전체 검사에서는 다른 깨진 파일도 드러난다")
    void load_filtersBeforeParsing_unrelatedInvalidJson() throws IOException {
        // given
        var files = Files.createDirectory(directory.resolve("tutorials"));
        try (var input = getClass().getResourceAsStream("/practice/tutorials/t25.json")) {
            Files.copy(input, files.resolve("t25.json"));
        }
        Files.writeString(files.resolve("broken.json"), "{");

        // when
        var catalog = CurriculumCatalog.selected(directory.toUri().toString(), Set.of("t25"), directory.resolve("only"));

        // then
        assertThat(catalog.findTutorial("t25")).isPresent();
        assertThatThrownBy(() -> CurriculumCatalog.all(directory.toUri().toString()))
                .hasMessageContaining("broken.json");
        assertThatThrownBy(() -> CurriculumCatalog.selected(directory.toUri().toString(),
                Set.of("missing"), directory.resolve("missing"))).isInstanceOf(IOException.class);
        Files.copy(files.resolve("t25.json"), files.resolve("broken.json"),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertThatThrownBy(() -> CurriculumCatalog.all(directory.toUri().toString())).hasMessageContaining("중복");
    }

    @Test
    @DisplayName("1-2는 주가를 퀴즈에서만 묻고 두 실습은 등락률을 평가한다")
    void check_acceptsQuizOnlyConcept_priceLesson() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("1-2", directory);

        // when
        CurriculumAssertions.check(lesson);

        // then
        assertThat(lesson.steps()).extracting(step -> step.concept())
                .containsExactly("price-change-rate", "price-change-rate");
        assertThat(lesson.quiz().questions().get(0).concept()).isEqualTo("stock-price");
    }

    @ParameterizedTest
    @CsvSource({
            "/steps/0, /steps/2, concept",
            "/steps/0, /steps/1, guided",
            "/quiz/questions/0, /quiz/questions/1, concept",
            "/quiz/questions/0, /quiz/questions/1, id"
    })
    @DisplayName("3-1의 개념 집합과 문항 수가 같아도 문항별 배정이 뒤바뀌면 거부한다")
    void check_rejectsSwappedAssignments_settlementLesson(String left, String right, String field) throws IOException {
        // given
        var mapper = JsonMapper.builder().build();
        var source = mapper.readTree(getClass().getResourceAsStream("/tutor/tutorials/tutorial-3-1.json"));
        var first = (ObjectNode) source.at(left);
        var second = (ObjectNode) source.at(right);
        var original = first.get(field);
        first.set(field, second.get(field));
        second.set(field, original);
        var files = Files.createDirectories(directory.resolve("tutorials"));
        Files.write(files.resolve("tutorial-3-1.json"), mapper.writeValueAsBytes(source));

        // when
        var lesson = CurriculumCatalog.all(directory.toUri().toString()).findTutorial("tutorial-3-1").orElseThrow();

        // then
        assertThatThrownBy(() -> CurriculumAssertions.check(lesson))
                .isInstanceOf(AssertionError.class).hasMessageContaining("tutorial-3-1");
    }

    @Test
    @DisplayName("다른 수업에서 등락률 퀴즈를 추가해도 5-1의 누락을 검출한다")
    void missingQuizPairs_detectsMissingPair_relocatedQuiz() {
        // given
        var actual = new java.util.HashMap<String, Set<String>>();
        CurriculumExpectations.LESSONS.forEach(lesson -> actual.put(lesson.id(), lesson.concepts()));
        actual.put("tutorial-5-1", Set.of("candlestick"));

        // when
        var gaps = CurriculumAssertions.missingQuizPairs(actual);

        // then
        assertThat(gaps).containsExactly("tutorial-5-1/price-change-rate");
        assertThat(CurriculumExpectations.LESSONS).hasSize(14);
        assertThat(CurriculumExpectations.LESSONS.stream().mapToInt(l -> l.concepts().size()).sum()).isEqualTo(25);
    }
}
