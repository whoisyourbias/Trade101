package com.trade101.domain.tutor.report.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.evaluation.model.ConceptEvaluation;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import com.trade101.domain.tutor.report.LearningReportProperties;
import com.trade101.domain.tutor.report.ReportLearningData;
import com.trade101.domain.tutor.report.ReportPromptBuilder;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PersonaLearningHistoryFactoryTest {
    private static final JsonMapper OBJECT_MAPPER = JsonMapper.builder().build();
    private static final TutorContentCatalog CATALOG = new TutorContentCatalog(new TutorContentLoader(OBJECT_MAPPER));

    private final PersonaLearningHistoryFactory factory = new PersonaLearningHistoryFactory(CATALOG);
    private final Map<String, ReportEvalPersona> personas = ReportEvalPersona.loadAll(OBJECT_MAPPER).stream()
            .collect(Collectors.toMap(ReportEvalPersona::id, persona -> persona));

    @Test
    @DisplayName("페르소나 A~E를 모두 읽고 실제 콘텐츠 키로 학습 이력을 만든다")
    void create_buildsHistory_allPersonaFiles() {
        // given
        var loaded = ReportEvalPersona.loadAll(OBJECT_MAPPER);

        // when
        var histories = loaded.stream().map(factory::create).toList();

        // then
        assertThat(loaded).extracting(ReportEvalPersona::id).containsExactly("A", "B", "C", "D", "E");
        assertThat(loaded).allSatisfy(persona -> {
            assertThat(persona.expectations().get("must").isArray()).isTrue();
            assertThat(persona.expectations().get("mustNot").isArray()).isTrue();
        });
        assertThat(histories).allSatisfy(history -> assertThat(history.lastCompletionId()).isNotNull());
    }

    @Test
    @DisplayName("A는 비교 이력 없이 모든 시작 개념을 숙달하고 B는 최종 정답률이 같지만 첫 시도 정답률이 낮다")
    void create_distinguishesRetry_personaAAndB() {
        // given
        var personaA = personas.get("A");
        var personaB = personas.get("B");

        // when
        LearningEvaluation evaluationA = evaluate(personaA);
        LearningEvaluation evaluationB = evaluate(personaB);
        ReportLearningData dataA = learningData(personaA, false);
        ReportLearningData dataB = learningData(personaB, false);

        // then
        assertThat(dataA.hasComparableHistory()).isFalse();
        assertThat(dataB.hasComparableHistory()).isTrue();
        assertThat(dataA.concepts()).isNotEmpty()
                .allSatisfy(concept -> assertThat(concept.status()).isEqualTo(MasteryStatus.MASTERED));
        assertThat(dataB.concepts()).allSatisfy(concept -> assertThat(concept.status()).isEqualTo(MasteryStatus.MASTERED));
        assertThat(startedConcepts(evaluationB).stream().map(ConceptEvaluation::finalAccuracy).toList())
                .isEqualTo(startedConcepts(evaluationA).stream().map(ConceptEvaluation::finalAccuracy).toList());
        assertThat(evaluationA.overallFirstTryAccuracy().percent()).isEqualTo(100);
        assertThat(evaluationB.overallFirstTryAccuracy().percent()).isLessThan(100);
    }

    @Test
    @DisplayName("C는 비교 이력이 없고 고른 보기가 있는 퀴즈 오답을 포함한다")
    void create_includesChosenIncorrectQuiz_personaC() {
        // given
        var persona = personas.get("C");

        // when
        ReportLearningData data = learningData(persona, false);

        // then
        assertThat(data.hasComparableHistory()).isFalse();
        assertThat(items(data)).anySatisfy(item -> assertThat(item.history()).singleElement()
                .isEqualTo(new ReportLearningData.QuizResult("INCORRECT", "8주 매도 접수, 체결 0주")));
    }

    @Test
    @DisplayName("D는 최신 회차에 퀴즈를 내지 않은 튜토리얼을 미제출로 표시한다")
    void create_marksLatestRunNotSubmitted_personaD() {
        // given
        var persona = personas.get("D");

        // when
        ReportLearningData data = learningData(persona, false);

        // then
        var firstTradeQuizzes = items(data).stream()
                .filter(item -> item.kind() == ItemKind.QUIZ && item.tutorial().equals("생애 첫 주식 거래")).toList();
        assertThat(firstTradeQuizzes).isNotEmpty().allSatisfy(item -> {
            assertThat(item.submission()).isEqualTo(ReportLearningData.QuizSubmission.NEVER_SUBMITTED);
            assertThat(item.history()).isEqualTo(List.of("NOT_SUBMITTED"));
        });
        assertThat(items(data)).anySatisfy(item -> assertThat(item.history()).singleElement()
                .isEqualTo(new ReportLearningData.QuizResult("INCORRECT", "11,000원")));
    }

    @Test
    @DisplayName("E는 튜토리얼 일곱 개의 여러 회차를 담고 해설을 넣어도 입력 상한 이내다")
    void create_staysWithinInputLimit_personaEWithExplanation() {
        // given
        var persona = personas.get("E");
        var properties = new LearningReportProperties();
        properties.setIncludeExplanation(true);
        var builder = new ReportPromptBuilder(CATALOG, OBJECT_MAPPER, properties);
        var history = factory.create(persona);

        // when
        ReportLearningData data = builder.build(history, new LearningEvaluator().evaluate(history.evaluationInput()));
        String input = builder.learningDataJson(data);

        // then
        assertThat(persona.history().stream().map(ReportEvalPersona.Run::tutorial).distinct()).hasSize(7);
        assertThat(data.hasComparableHistory()).isTrue();
        assertThat(items(data)).anySatisfy(item -> assertThat(item.attempts()).isEqualTo(3));
        assertThat(input).contains("가상전자", "\"explanation\"");
        String instructions = builder.instructions();
        assertThat(input.codePointCount(0, input.length()) + instructions.codePointCount(0, instructions.length()))
                .isLessThanOrEqualTo(properties.getMaxInputLength());
    }

    @Test
    @DisplayName("독립 실습 결과가 빠진 회차는 잘못된 페르소나로 거절한다")
    void create_rejectsPersona_missingIndependentStep() {
        // given
        var persona = new ReportEvalPersona("X", "잘못된 이력", List.of(new ReportEvalPersona.Run("tutorial-2-3",
                Map.of("s1", "FIRST_TRY_CORRECT"), null)), OBJECT_MAPPER.createObjectNode());

        // when / then
        assertThatThrownBy(() -> factory.create(persona))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tutorial-2-3");
    }

    private LearningEvaluation evaluate(ReportEvalPersona persona) {
        return new LearningEvaluator().evaluate(factory.create(persona).evaluationInput());
    }

    private ReportLearningData learningData(ReportEvalPersona persona, boolean includeExplanation) {
        var properties = new LearningReportProperties();
        properties.setIncludeExplanation(includeExplanation);
        var history = factory.create(persona);
        return new ReportPromptBuilder(CATALOG, OBJECT_MAPPER, properties)
                .build(history, new LearningEvaluator().evaluate(history.evaluationInput()));
    }

    private List<ConceptEvaluation> startedConcepts(LearningEvaluation evaluation) {
        return evaluation.concepts().stream().filter(concept -> concept.status() != MasteryStatus.NOT_STARTED).toList();
    }

    private List<ReportLearningData.ItemData> items(ReportLearningData data) {
        return data.concepts().stream().flatMap(concept -> concept.items().stream()).toList();
    }
}
