package com.trade101.domain.tutor.dto;

import static org.assertj.core.api.Assertions.assertThat;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.evaluation.EvaluationTargetFactory;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.report.ReportNarrative;
import com.trade101.domain.tutor.report.ReportSnapshot;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class LearningReportResponseTest {
    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private final TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(objectMapper));
    private final Instant generatedAt = Instant.parse("2026-12-22T00:06:00.123456Z");

    @Test
    @DisplayName("섹션은 고정된 순서와 한글 제목을 쓰고 본문의 줄바꿈을 보존한다")
    void from_preservesSections_growthPresent() {
        // given
        var snapshot = snapshot();
        var narrative = new ReportNarrative("요약\n설명", "강점", "보완", "성장", "조언");

        // when
        var response = LearningReportResponse.from(generatedAt, snapshot, narrative);

        // then
        assertThat(response.sections()).extracting(ReportSectionResponse::key)
                .containsExactly("SUMMARY", "STRENGTHS", "IMPROVEMENTS", "GROWTH", "ADVICE");
        assertThat(response.sections()).extracting(ReportSectionResponse::title)
                .containsExactly("종합 평가", "강점", "보완점", "성장 기록", "학습 조언");
        assertThat(response.sections().get(0).body()).isEqualTo("요약\n설명");
        assertThat(response.evaluation()).isEqualTo(snapshot.evaluation());
    }

    @Test
    @DisplayName("성장 문장이 null이면 GROWTH 섹션 전체를 생략한다")
    void from_omitsGrowth_nullGrowth() {
        // given
        var narrative = new ReportNarrative("요약", "강점", "보완", null, "조언");

        // when
        var response = LearningReportResponse.from(generatedAt, snapshot(), narrative);

        // then
        assertThat(response.sections()).extracting(ReportSectionResponse::key)
                .containsExactly("SUMMARY", "STRENGTHS", "IMPROVEMENTS", "ADVICE");
    }

    @Test
    @DisplayName("모든 평가 개념의 이름과 평가값을 보존하고 items만 제외한 스냅숏을 재현한다")
    void from_preservesEvaluationSnapshot_allConcepts() {
        // given
        var evaluation = new LearningEvaluator().evaluate(new EvaluationInput(catalog.evaluationConcepts(),
                new EvaluationTargetFactory().create(catalog), List.of(), List.of()));
        var expected = (ObjectNode) objectMapper.valueToTree(evaluation);
        expected.path("concepts").forEach(concept -> ((ObjectNode) concept).remove("items"));

        // when
        var snapshot = ReportSnapshot.from(evaluation, catalog);
        var restored = objectMapper.readValue(objectMapper.writeValueAsString(snapshot), ReportSnapshot.class);

        // then
        assertThat(restored).isEqualTo(snapshot);
        assertThat((ObjectNode) objectMapper.valueToTree(restored.evaluation())).isEqualTo(expected);
        assertThat(restored.conceptNames().keySet()).containsExactlyInAnyOrderElementsOf(
                evaluation.concepts().stream().map(concept -> concept.conceptId()).toList());
        restored.conceptNames().forEach((id, name) -> assertThat(name)
                .isEqualTo(catalog.findConcept(id).orElseThrow().name()));
        assertThat(restored.evaluation().areas()).hasSize(5);
    }

    @Test
    @DisplayName("발행 시각은 UTC Z를 포함한 ISO-8601 문자열로 직렬화한다")
    void from_serializesUtcInstant_generatedTime() {
        // given
        var response = LearningReportResponse.from(generatedAt, snapshot(),
                new ReportNarrative("요약", "강점", "보완", null, "조언"));

        // when
        var json = objectMapper.readTree(objectMapper.writeValueAsString(response));

        // then
        assertThat(json.path("generatedAt").asString()).isEqualTo("2026-12-22T00:06:00.123456Z");
        assertThat(json.properties()).hasSize(4);
        assertThat(json.toString()).doesNotContain("\"items\"", "narrative");
    }

    private ReportSnapshot snapshot() {
        return ReportSnapshot.from(new LearningEvaluator().evaluate(new EvaluationInput(catalog.evaluationConcepts(),
                new EvaluationTargetFactory().create(catalog), List.of(), List.of())), catalog);
    }
}
