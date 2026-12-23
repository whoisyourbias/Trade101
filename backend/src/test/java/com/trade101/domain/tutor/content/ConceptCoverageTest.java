package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.evaluation.EvaluationTargetFactory;
import com.trade101.domain.tutor.evaluation.model.EvaluationConcept;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ConceptCoverageTest {
    private static final Set<String> LESSONS = Set.of("a", "b");
    private static final List<EvaluationConcept> CONCEPTS = CurriculumExpectations.AREAS.entrySet().stream()
            .map(entry -> new EvaluationConcept(entry.getKey(), entry.getValue())).toList();

    @Test
    @DisplayName("같은 하위 ID는 수업·종류로 구별하며 중복과 따라 하기는 독립 문항을 늘리지 않는다")
    void inspect_countsUniqueKeys_guidedOrRepeated() {
        // given
        var first = item("a", ItemKind.PRACTICE, "id");
        var second = item("b", ItemKind.PRACTICE, "id");
        var quiz = item("a", ItemKind.QUIZ, "id");

        // when
        var enough = count(first, second, quiz);
        var shortfall = count(first, first, quiz, new EvaluationTarget(second.itemKey(), "quantity", true));
        var noQuiz = count(first, second, item("a", ItemKind.PRACTICE, "other"));

        // then
        assertThat(enough.complete()).isTrue();
        assertThat(enough.practices()).isEqualTo(2);
        assertThat(shortfall.missing()).isOne();
        assertThat(noQuiz.missingQuiz()).isOne();
        assertThat(noQuiz.complete()).isFalse();
        assertThat(count().missing()).isEqualTo(3);
    }

    @Test
    @DisplayName("평가 영역에 등록된 모든 개념을 문항이 없어도 표시하고 영역 오류를 거부한다")
    void inspect_includesEmptyConcepts_selectedArea() {
        // given
        var price = new EvaluationTarget(new ItemKey("a", ItemKind.QUIZ, "q1"), "price-change-rate", false);

        // when
        var chart = inspect(LearningArea.CHART, price);
        var portfolio = inspect(LearningArea.PORTFOLIO, price);

        // then
        assertThat(chart.keySet()).containsExactlyInAnyOrder("candlestick", "volume", "moving-average");
        assertThat(portfolio).hasSize(5);
        assertThat(inspect(LearningArea.BASIC, price).get("price-change-rate").quizzes()).isOne();
        assertThatThrownBy(() -> ConceptCoverage.inspect(LESSONS, List.of(price), List.of(),
                CurriculumExpectations.AREAS, Set.of(LearningArea.CHART))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ConceptCoverage.inspect(LESSONS, List.of(),
                List.of(new EvaluationConcept("volume", LearningArea.ORDER)),
                java.util.Map.of("volume", LearningArea.CHART), Set.of(LearningArea.CHART)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("전체 카탈로그에서 1-1만 고르면 수량 실습 하나를 따라 하기로 바꿀 때 한 문항이 부족하다")
    void inspect_detectsShortfall_guidedQuantityStep() {
        // given
        var catalog = new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));
        var lessons = Set.of("tutorial-1-1");
        var areas = Set.of(LearningArea.BASIC);
        var step = catalog.findTutorial("tutorial-1-1").orElseThrow().steps().get(4);
        var guided = new ItemKey("tutorial-1-1", ItemKind.PRACTICE, step.id());
        var changed = new EvaluationTargetFactory().create(catalog).stream()
                .filter(target -> lessons.contains(target.itemKey().tutorialId()))
                .map(target -> target.itemKey().equals(guided)
                        ? new EvaluationTarget(guided, target.conceptId(), true) : target)
                .toList();

        // when
        var original = ConceptCoverage.inspect(catalog, lessons, CurriculumExpectations.AREAS, areas);
        var counts = ConceptCoverage.inspect(lessons, changed, catalog.evaluationConcepts(),
                CurriculumExpectations.AREAS, areas);

        // then
        assertThat(original.get("price-change-rate").keys()).isEmpty();
        assertThat(original.get("quantity").complete()).isTrue();
        assertThat(original.get("quantity").area()).isEqualTo(LearningArea.BASIC);
        assertThat(original.get("quantity").total()).isEqualTo(3);
        assertThat(counts.get("quantity").missing()).isOne();
        assertThat(counts.get("quantity").keys()).doesNotContain(guided);
        assertThatThrownBy(() -> ConceptCoverage.inspect(catalog, Set.of("missing"),
                CurriculumExpectations.AREAS, areas)).isInstanceOf(IllegalArgumentException.class);
    }

    private EvaluationTarget item(String lesson, ItemKind kind, String id) {
        return new EvaluationTarget(new ItemKey(lesson, kind, id), "quantity", false);
    }

    private ConceptCoverage.Count count(EvaluationTarget... items) {
        return inspect(LearningArea.BASIC, items).get("quantity");
    }

    private java.util.Map<String, ConceptCoverage.Count> inspect(LearningArea area, EvaluationTarget... items) {
        return ConceptCoverage.inspect(LESSONS, List.of(items), CONCEPTS, CurriculumExpectations.AREAS, Set.of(area));
    }
}
