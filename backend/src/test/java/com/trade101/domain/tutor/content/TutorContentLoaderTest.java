package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.evaluation.model.EvaluationConcept;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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
        assertThat(concepts).hasSize(27).extracting("id").contains(
                "market-order", "limit-order", "sell-order", "take-profit", "stop-loss", "pending-order", "reserved-cash");
        assertThat(tutorials).extracting(Tutorial::id)
                .contains("tutorial-01", "tutorial-02", "tutorial-03");
        assertThat(tutorial.scenario().stocks()).isNotEmpty();
        assertThat(tutorial.steps()).extracting("type").contains(StepType.INFO, StepType.ACTION);
        assertThat(tutorial.quiz().questions()).hasSize(3);
        assertThat(tutorial.quiz().passScore()).isEqualTo(2);
        assertThatThrownBy(concepts::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(tutorials::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("기존 01~03의 모든 안내·실습·퀴즈는 선언된 평가 개념에 연결된다")
    void loadTutorials_assignsEvaluationConcepts_legacyContent() {
        // given
        TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(objectMapper));
        List<String> evaluationIds = catalog.evaluationConcepts().stream().map(EvaluationConcept::conceptId).toList();
        Map<String, List<String>> expectedConcepts = Map.of(
                "tutorial-01", List.of("order-type"),
                "tutorial-02", List.of("buy-and-sell", "unrealized-realized-pnl"),
                "tutorial-03", List.of("order-execution", "deposit-and-orderable-cash"));

        // when
        List<Tutorial> tutorials = catalog.tutorialsInOrder().stream()
                .filter(tutorial -> expectedConcepts.containsKey(tutorial.id())).toList();

        // then
        assertThat(tutorials).extracting(Tutorial::id).containsExactlyElementsOf(expectedConcepts.keySet().stream().sorted().toList());
        for (Tutorial tutorial : tutorials) {
            assertThat(tutorial.concepts()).containsExactlyElementsOf(expectedConcepts.get(tutorial.id()));
            assertThat(evaluationIds).containsAll(tutorial.concepts());
            assertThat(tutorial.concepts()).containsAll(tutorial.steps().stream().map(step -> step.concept()).toList());
            assertThat(tutorial.concepts()).containsAll(tutorial.quiz().questions().stream().map(question -> question.concept()).toList());
        }
    }

    @Test
    @DisplayName("기존 일곱 개념을 보존하고 설계의 스무 평가 개념과 영역을 읽는다")
    void evaluationConcepts_readsTwentyConcepts_packagedContent() {
        // given
        TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(objectMapper));
        Map<LearningArea, List<String>> expectedConcepts = Map.of(
                LearningArea.BASIC, List.of("stock-price", "quantity", "buy-and-sell", "price-change-rate"),
                LearningArea.ORDER, List.of("quote", "order-type", "order-execution", "order-amend-cancel"),
                LearningArea.SETTLEMENT, List.of("cash-and-holding-change", "deposit-and-orderable-cash", "trading-cost", "settlement"),
                LearningArea.PORTFOLIO, List.of("holdings", "market-value", "average-price", "unrealized-realized-pnl", "return-rate"),
                LearningArea.CHART, List.of("candlestick", "volume", "moving-average"));

        // when
        List<EvaluationConcept> concepts = catalog.evaluationConcepts();

        // then
        assertThat(concepts).hasSize(20);
        expectedConcepts.forEach((area, ids) -> {
            assertThat(concepts).filteredOn(concept -> concept.area() == area)
                    .extracting(EvaluationConcept::conceptId).containsExactlyInAnyOrderElementsOf(ids);
            for (String id : ids) {
                Concept concept = catalog.findConcept(id).orElseThrow();
                assertThat(concept.area()).isEqualTo(area.name());
                assertThat(concept.name()).isNotBlank();
                assertThat(concept.summary()).isNotBlank();
            }
        });
        assertThat(catalog.concepts()).filteredOn(concept -> concept.area() == null)
                .extracting(Concept::id).containsExactly(
                        "market-order", "limit-order", "sell-order", "take-profit", "stop-loss", "pending-order", "reserved-cash");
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

    @Test
    @DisplayName("카탈로그는 영역이 있는 개념만 평가 개념으로 제공한다")
    void evaluationConcepts_returnsOnlyAssignedConcepts_legacyConceptMixed() throws IOException {
        // given
        writeContent();
        List<Concept> concepts = List.of(TutorContentFixtures.concepts().get(0),
                new Concept("order-type", "주문 유형", "설명", "ORDER"));
        Files.writeString(contentDirectory.resolve("concepts.json"), objectMapper.writeValueAsString(concepts));
        TutorContentCatalog tutorContentCatalog = new TutorContentCatalog(
                new TutorContentLoader(objectMapper, contentDirectory.toUri().toString()));

        // when
        List<EvaluationConcept> evaluationConcepts = tutorContentCatalog.evaluationConcepts();

        // then
        assertThat(evaluationConcepts).containsExactly(
                new EvaluationConcept("order-type", LearningArea.ORDER));
        assertThatThrownBy(evaluationConcepts::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "null", "string", "fraction"})
    @DisplayName("예상 시간은 원본 JSON에서 정수로 제공해야 한다")
    void loadTutorials_rejectsInvalidMinutes_beforeCoercion(String input) throws IOException {
        // given
        writeContent();
        Path path = contentDirectory.resolve("tutorials/tutorial-01.json");
        ObjectNode lesson = (ObjectNode) objectMapper.readTree(Files.readString(path));
        switch (input) {
            case "missing" -> lesson.remove("estimatedMinutes");
            case "null" -> lesson.putNull("estimatedMinutes");
            case "string" -> lesson.put("estimatedMinutes", "10");
            case "fraction" -> lesson.put("estimatedMinutes", 1.5);
        }
        Files.writeString(path, objectMapper.writeValueAsString(lesson));
        var loader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // when
        // then
        assertThatThrownBy(loader::loadTutorials).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tutorial-01.json").hasMessageContaining("estimatedMinutes");
    }

    @ParameterizedTest
    @CsvSource({"title, 123", "title, true", "description, 123", "description, false", "name, 123", "name, true"})
    @DisplayName("홈 표시 문구가 숫자나 불리언이면 파일명과 ID, 필드명을 포함해 로드를 거부한다")
    void loadContent_rejectsNonStringDisplayText_beforeCoercion(String field, String value) throws IOException {
        // given
        writeContent();
        boolean concept = field.equals("name");
        Path path = contentDirectory.resolve(concept ? "concepts.json" : "tutorials/tutorial-01.json");
        var root = objectMapper.readTree(Files.readString(path));
        ObjectNode item = (ObjectNode) (concept ? root.get(0) : root);
        item.set(field, objectMapper.readTree(value));
        Files.writeString(path, objectMapper.writeValueAsString(root));
        var loader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // when
        // then
        assertThatThrownBy(() -> new TutorContentCatalog(loader))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(path.getFileName().toString())
                .hasMessageContaining(concept ? "market-order" : "tutorial-test")
                .hasMessageContaining(field);
    }

    @Test
    @DisplayName("숫자나 불리언처럼 보이는 문자열은 앞뒤 공백까지 그대로 읽는다")
    void loadContent_preservesDisplayText_stringValues() throws IOException {
        // given
        writeContent();
        var lesson = TutorContentFixtures.tutorial().title(" 123 ").description("false").build();
        Files.writeString(contentDirectory.resolve("tutorials/tutorial-01.json"), objectMapper.writeValueAsString(lesson));
        Files.writeString(contentDirectory.resolve("concepts.json"), """
                [{"id":"market-order","name":" true ","summary":"설명"}]
                """);
        var loader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // when
        var catalog = new TutorContentCatalog(loader);

        // then
        var loaded = catalog.findTutorial("tutorial-test").orElseThrow();
        assertThat(loaded.title()).isEqualTo(" 123 ");
        assertThat(loaded.description()).isEqualTo("false");
        assertThat(catalog.findConcept("market-order").orElseThrow().name()).isEqualTo(" true ");
    }

    private void writeContent() throws IOException {
        Files.createDirectories(contentDirectory.resolve("tutorials"));
        Files.writeString(contentDirectory.resolve("concepts.json"), objectMapper.writeValueAsString(TutorContentFixtures.concepts()));
        Files.writeString(contentDirectory.resolve("tutorials/tutorial-01.json"),
                objectMapper.writeValueAsString(TutorContentFixtures.tutorial().build()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown", "target", "unit", "source", "duplicate", "area", "guided", "feedback",
            "concept", "type", "forbidden", "quantity", "expected", "row", "missing", "select", "tick", "answerSpec"})
    @DisplayName("문항 오류가 있으면 파일과 수업 및 해당 단계 위치에서 시작을 중단한다")
    void loadTutorials_rejectsBrokenLesson_invalidField(String field) throws IOException {
        // given
        Files.createDirectories(contentDirectory.resolve("tutorials"));
        var loader = new PracticeCatalog();
        Files.writeString(contentDirectory.resolve("concepts.json"), objectMapper.writeValueAsString(loader.loadConcepts()));
        var root = (ObjectNode) objectMapper.readTree(
                getClass().getResourceAsStream("/practice/tutorials/t25.json"));
        var first = (ObjectNode) root.path("steps").get(0);
        var row = (ObjectNode) first.at("/material/data/rows/0");
        var target = (ObjectNode) first.at("/answerSpec/targets/0");
        switch (field) {
            case "unknown" -> row.put("expected", "hidden");
            case "target" -> target.put("typo", "oops");
            case "unit" -> ((ObjectNode) root.at("/steps/2/answerSpec")).remove("unit");
            case "source" -> ((ObjectNode) first.path("material")).put("source", "PORTFOLIO");
            case "duplicate" -> target.put("id", "sell-qty");
            case "area" -> root.remove("area");
            case "guided" -> first.remove("guided");
            case "feedback" -> first.remove("feedback");
            case "concept" -> first.put("concept", "unknown");
            case "type" -> first.put("type", "BAD");
            case "forbidden" -> first.putArray("allowedActions").add("BUY");
            case "quantity" -> row.put("quantity", -1);
            case "expected" -> ((ObjectNode) first.get("expected")).put("targetId", "other");
            case "row" -> target.put("rowId", "missing");
            case "missing" -> row.remove("side");
            case "select" -> target.put("field", "unknown");
            case "tick" -> first.remove("tick");
            case "answerSpec" -> first.remove("answerSpec");
        }
        Files.writeString(contentDirectory.resolve("tutorials/test.json"), objectMapper.writeValueAsString(root));

        // when
        var invalid = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // then
        assertThatThrownBy(() -> new TutorContentCatalog(invalid)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("test.json").hasMessageContaining("t25")
                .hasMessageContaining(field.equals("area") ? "area" : field.equals("unit") ? "s3" : "s1")
                .hasMessageNotContaining("hidden");
    }

    @ParameterizedTest
    @ValueSource(strings = {"quantity", "reservedQuantity", "availableQuantity", "cash", "reservedCash", "availableCash"})
    @DisplayName("회원 잔고의 수량과 금액은 서로 다른 단위를 요구한다")
    void loadTutorials_rejectsWrongUnit_liveBalance(String field) throws IOException {
        // given
        Files.createDirectories(contentDirectory.resolve("tutorials"));
        Files.writeString(contentDirectory.resolve("concepts.json"),
                objectMapper.writeValueAsString(new PracticeCatalog().loadConcepts()));
        var root = objectMapper.readTree(getClass().getResourceAsStream("/practice/tutorials/live.json"));
        ((ObjectNode) root.at("/steps/1/expected")).put("field", field);
        ((ObjectNode) root.at("/steps/1/answerSpec")).put("unit", field.endsWith("ash") ? "주" : "원");
        Files.writeString(contentDirectory.resolve("tutorials/test.json"), objectMapper.writeValueAsString(root));

        // when
        var loader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // then
        assertThatThrownBy(() -> new TutorContentCatalog(loader)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("live").hasMessageContaining("/e").hasMessageContaining("단위");
    }

    @Test
    @DisplayName("선택 대상은 값이 같아도 칸이 다르면 허용하고 ID만 다른 같은 칸은 거부한다")
    void loadTutorials_rejectsDuplicateCell_differentTargetIds() throws IOException {
        // given
        Files.createDirectories(contentDirectory.resolve("tutorials"));
        Files.writeString(contentDirectory.resolve("concepts.json"),
                objectMapper.writeValueAsString(new PracticeCatalog().loadConcepts()));
        var root = objectMapper.readTree(getClass().getResourceAsStream("/practice/tutorials/t25.json"));
        ((ObjectNode) root.at("/steps/0/material/data/rows/0")).put("quantity", 10100);
        var path = contentDirectory.resolve("tutorials/test.json");
        Files.writeString(path, objectMapper.writeValueAsString(root));
        var loader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // when
        var valid = new TutorContentCatalog(loader);
        ((ObjectNode) root.at("/steps/0/answerSpec/targets/1")).put("field", "limitPrice");
        Files.writeString(path, objectMapper.writeValueAsString(root));

        // then
        assertThat(valid.findTutorial("t25")).isPresent();
        assertThatThrownBy(() -> new TutorContentCatalog(loader)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("test.json").hasMessageContaining("t25").hasMessageContaining("/s1")
                .hasMessageContaining("선택 대상 중복");
    }

    @ParameterizedTest
    @ValueSource(strings = {"symbol", "missing", "field", "unit", "rows", "rowId"})
    @DisplayName("동적 손익 문항은 등록 종목과 항목, 단위, 자료 출처를 기동 시 검증한다")
    void loadTutorials_rejectsInvalidPnl_dynamicBalance(String invalid) throws IOException {
        // given
        Files.createDirectories(contentDirectory.resolve("tutorials"));
        Files.writeString(contentDirectory.resolve("concepts.json"),
                objectMapper.writeValueAsString(new PracticeCatalog().loadConcepts()));
        var root = objectMapper.readTree(getClass().getResourceAsStream("/practice/tutorials/live.json"));
        var data = (ObjectNode) root.at("/steps/1/material/data");
        var expected = (ObjectNode) root.at("/steps/1/expected");
        expected.put("field", "weight");
        ((ObjectNode) root.at("/steps/1/answerSpec")).put("unit", "%");
        switch (invalid) {
            case "symbol" -> data.put("symbol", "UNKNOWN");
            case "missing" -> data.remove("symbol");
            case "field" -> expected.put("field", "unsupported");
            case "unit" -> ((ObjectNode) root.at("/steps/1/answerSpec")).put("unit", "원");
            case "rows" -> data.putArray("rows");
            case "rowId" -> ((ObjectNode) root.at("/steps/2/answerSpec/targets/0")).put("rowId", "BBB");
            default -> throw new AssertionError(invalid);
        }
        Files.writeString(contentDirectory.resolve("tutorials/test.json"), objectMapper.writeValueAsString(root));

        // when
        var loader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());

        // then
        assertThatThrownBy(() -> new TutorContentCatalog(loader)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("live").hasMessageContaining(invalid.equals("rowId") ? "/f" : "/e");
    }
}
