package com.trade101.domain.tutor.evaluation.model;

import com.trade101.domain.tutor.content.model.LearningArea;
import java.util.List;

public record ConceptEvaluation(String conceptId, LearningArea area, Ratio progress, Ratio finalAccuracy,
                                MasteryStatus status, List<MasteryReason> reasons,
                                int judgedIndependentItemCount, int correctQuizCount,
                                Ratio firstTryAccuracy, Ratio retrySuccessRate, List<ItemEvaluation> items) {
    public ConceptEvaluation {
        reasons = List.copyOf(reasons);
        items = List.copyOf(items);
    }
}
