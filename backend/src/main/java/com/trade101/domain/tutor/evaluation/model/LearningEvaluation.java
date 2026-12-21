package com.trade101.domain.tutor.evaluation.model;

import java.util.List;

public record LearningEvaluation(Integer overallProgressPercent, Ratio overallFirstTryAccuracy,
                                 Ratio overallRetrySuccessRate, List<AreaEvaluation> areas,
                                 List<ConceptEvaluation> concepts) {
    public LearningEvaluation {
        areas = List.copyOf(areas);
        concepts = List.copyOf(concepts);
    }
}
