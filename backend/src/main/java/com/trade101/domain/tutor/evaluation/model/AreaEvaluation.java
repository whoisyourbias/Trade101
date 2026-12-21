package com.trade101.domain.tutor.evaluation.model;

import com.trade101.domain.tutor.content.model.LearningArea;
import java.util.List;

public record AreaEvaluation(LearningArea area, Integer progressPercent, List<String> conceptIds) {
    public AreaEvaluation {
        conceptIds = List.copyOf(conceptIds);
    }
}
