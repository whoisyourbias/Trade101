package com.trade101.domain.tutor.evaluation.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.model.LearningArea;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LearningEvaluationTest {
    @Test
    @DisplayName("최상위 결과와 개념·영역의 목록은 원본 변경으로부터 보호되며 평가 전 정답률은 null을 유지한다")
    void constructor_preservesImmutableResult_mutableNestedSources() {
        // given
        var reasons = new ArrayList<>(List.of(MasteryReason.NOT_STARTED));
        var items = new ArrayList<>(List.of(new ItemEvaluation(
                new ItemKey("tutorial-01", ItemKind.PRACTICE, "s1"), false, ItemOutcome.NOT_ATTEMPTED)));
        var conceptIds = new ArrayList<>(List.of("order-type"));
        var concept = new ConceptEvaluation("order-type", LearningArea.ORDER,
                Ratio.of(0, 1), null, MasteryStatus.NOT_STARTED, reasons, 0, 0, null, null, items);
        var area = new AreaEvaluation(LearningArea.ORDER, 0, conceptIds);
        var areas = new ArrayList<>(List.of(area));
        var concepts = new ArrayList<>(List.of(concept));

        // when
        var evaluation = new LearningEvaluation(0, null, null, areas, concepts);
        reasons.clear();
        items.clear();
        conceptIds.clear();
        areas.clear();
        concepts.clear();

        // then
        assertThat(evaluation.areas()).containsExactly(area);
        assertThat(evaluation.concepts()).containsExactly(concept);
        assertThat(concept.reasons()).containsExactly(MasteryReason.NOT_STARTED);
        assertThat(concept.items()).hasSize(1);
        assertThat(area.conceptIds()).containsExactly("order-type");
        assertThat(evaluation.overallProgressPercent()).isZero();
        assertThat(evaluation.overallFirstTryAccuracy()).isNull();
        assertThat(evaluation.overallRetrySuccessRate()).isNull();
        assertThat(concept.progress()).isEqualTo(Ratio.of(0, 1));
        assertThat(concept.finalAccuracy()).isNull();
        assertThat(concept.firstTryAccuracy()).isNull();
        assertThat(concept.retrySuccessRate()).isNull();
        assertThat(area.progressPercent()).isZero();
        assertThatThrownBy(() -> evaluation.areas().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> evaluation.concepts().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> concept.reasons().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> concept.items().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> area.conceptIds().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
