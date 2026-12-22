package com.trade101.domain.tutor.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.MasteryReason;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import java.util.List;

public record ReportLearningData(List<ConceptData> concepts, List<String> notStartedConcepts,
                                 boolean hasComparableHistory) {
    public ReportLearningData {
        concepts = List.copyOf(concepts);
        notStartedConcepts = List.copyOf(notStartedConcepts);
    }

    public record ConceptData(String name, String summary, MasteryStatus status, List<MasteryReason> reasons,
                              List<String> reasonDescriptions, String firstTryAccuracy, String retrySuccessRate,
                              List<ItemData> items) {
        public ConceptData {
            reasons = List.copyOf(reasons);
            reasonDescriptions = List.copyOf(reasonDescriptions);
            items = List.copyOf(items);
        }
    }

    public record ItemData(ItemKind kind, String tutorial, String text, int attempts,
                           @JsonInclude(JsonInclude.Include.NON_NULL) Boolean latestRunNotSubmitted,
                           List<?> history,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String explanation) {
        public ItemData {
            history = List.copyOf(history);
        }
    }

    public record QuizResult(String result,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String chosen) {
    }
}
