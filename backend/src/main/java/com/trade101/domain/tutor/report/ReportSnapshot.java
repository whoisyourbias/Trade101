package com.trade101.domain.tutor.report;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.evaluation.model.AreaEvaluation;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.evaluation.model.MasteryReason;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import com.trade101.domain.tutor.evaluation.model.Ratio;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record ReportSnapshot(Map<String, String> conceptNames, Evaluation evaluation) {
    public ReportSnapshot {
        conceptNames = Map.copyOf(conceptNames);
    }

    public static ReportSnapshot from(LearningEvaluation evaluation, TutorContentCatalog catalog) {
        Map<String, String> names = new LinkedHashMap<>();
        List<ConceptResult> concepts = evaluation.concepts().stream().map(concept -> {
            names.put(concept.conceptId(), catalog.findConcept(concept.conceptId()).orElseThrow().name());
            return new ConceptResult(concept.conceptId(), concept.area(), concept.progress(), concept.finalAccuracy(),
                    concept.status(), concept.reasons(), concept.judgedIndependentItemCount(), concept.correctQuizCount(),
                    concept.firstTryAccuracy(), concept.retrySuccessRate());
        }).toList();
        return new ReportSnapshot(names, new Evaluation(evaluation.overallProgressPercent(),
                evaluation.overallFirstTryAccuracy(), evaluation.overallRetrySuccessRate(), evaluation.areas(), concepts));
    }

    @Schema(description = "발행 시점 학습 평가. 문항별 상세 결과는 제외한다")
    public record Evaluation(
            @Schema(description = "전체 진척도. 평가 대상이 없으면 null", nullable = true) Integer overallProgressPercent,
            @Schema(description = "독립 실습 첫 시도 정답률. 대상이 없으면 null", nullable = true) Ratio overallFirstTryAccuracy,
            @Schema(description = "독립 실습 재시도 성공률. 대상이 없으면 null", nullable = true) Ratio overallRetrySuccessRate,
            @Schema(description = "LearningArea 순서의 5개 영역") List<AreaEvaluation> areas,
            @Schema(description = "전체 평가 개념의 발행 당시 결과") List<ConceptResult> concepts) {
        public Evaluation {
            areas = List.copyOf(areas);
            concepts = List.copyOf(concepts);
        }
    }

    @Schema(description = "기존 학습 평가와 같은 수치·숙달 판정. items 제외")
    public record ConceptResult(String conceptId, LearningArea area,
                                @Schema(description = "진척도. 평가 문항이 없으면 null", nullable = true) Ratio progress,
                                @Schema(description = "최종 정답률. 판정 문항이 없으면 null", nullable = true) Ratio finalAccuracy,
                                MasteryStatus status, List<MasteryReason> reasons,
                                int judgedIndependentItemCount, int correctQuizCount,
                                @Schema(nullable = true) Ratio firstTryAccuracy,
                                @Schema(nullable = true) Ratio retrySuccessRate) {
        public ConceptResult {
            reasons = List.copyOf(reasons);
        }
    }
}
